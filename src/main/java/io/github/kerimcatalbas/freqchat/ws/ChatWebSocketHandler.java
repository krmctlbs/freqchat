package io.github.kerimcatalbas.freqchat.ws;



import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kerimcatalbas.freqchat.core.ChatMessage;
import io.github.kerimcatalbas.freqchat.core.FrequencyManager;
import io.github.kerimcatalbas.freqchat.core.MessageType;
import io.github.kerimcatalbas.freqchat.core.NicknameGenerator;
import io.github.kerimcatalbas.freqchat.core.SessionUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private static final Logger logger = LoggerFactory.getLogger(ChatWebSocketHandler.class);
    private final FrequencyManager frequencyManager;
    private final ObjectMapper mapper = new ObjectMapper();

    // rate limit: user -> timestamps
	private final Map<String, Deque<Long>> messageTimestamps = new ConcurrentHashMap<>();
	private static final int MAX_MSG_PER_SECOND = 3;
	private static final long WINDOW_MS = 1000L;

	// moderation: user -> mute end time (ms)
	private final Map<String, Long> mutedUntil = new ConcurrentHashMap<>();
	private static final long MUTE_DURATION_MS = 10_000L;

	// Banned patterns loaded from banned-words.dict file
	private final List<Pattern> bannedPatterns = loadBannedPatterns();

    public ChatWebSocketHandler(FrequencyManager frequencyManager) {
        this.frequencyManager = frequencyManager;
    }

	/**
	 * Loads banned word patterns from banned-words.dict file.
	 * Falls back to empty list if file is not found.
	 * Format:
	 * - Lines starting with '#' are comments.
	 * - Lines starting with 'regex:' are treated as full regex patterns.
	 * - Other lines are treated as simple words (wrapped with word boundaries).
	 */
	private List<Pattern> loadBannedPatterns() {
		List<Pattern> patterns = new ArrayList<>();
		
		try {
			InputStream inputStream = getClass().getClassLoader()
					.getResourceAsStream("banned-words.dict");
			
			if (inputStream == null) {
				logger.warn("banned-words.dict not found. Using empty banned words list.");
				return patterns;
			}
			
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
				
				String line;
				while ((line = reader.readLine()) != null) {
					line = line.trim();
					
					// Skip empty lines and comments
					if (line.isEmpty() || line.startsWith("#")) {
						continue;
					}
					
					// Handle regex patterns
					if (line.startsWith("regex:")) {
						String regex = line.substring(6).trim();
						if (!regex.isEmpty()) {
							patterns.add(Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
						}
					} else {
						// Simple word - wrap with word boundaries
						String escaped = Pattern.quote(line);
						patterns.add(Pattern.compile("\\b" + escaped + "\\b", Pattern.CASE_INSENSITIVE));
					}
				}
			}
			
			logger.info("✅ Loaded {} banned word patterns from banned-words.dict", patterns.size());
			
		} catch (Exception e) {
			logger.error("❌ Error loading banned-words.dict: {}", e.getMessage(), e);
		}
		
		return patterns;
	}

    @Override
    protected void handleTextMessage(@NonNull WebSocketSession session, @NonNull TextMessage message) {
        try {
            ChatMessage msg =
                    mapper.readValue(message.getPayload(), ChatMessage.class);

            if (msg.getType() == MessageType.JOIN) {
                handleJoin(session, msg);
            } else if (msg.getType() == MessageType.MSG) {
                handleMessage(session, msg);
            }

        } catch (Exception e) {
            logger.error("Error handling text message", e);
        }
    }

    private void handleJoin(WebSocketSession session, ChatMessage msg) throws Exception {
		// Get existing user (if any)
		SessionUser existing =
				(SessionUser) session.getAttributes().get("user");

		String username;
		if (existing != null) {
			username = existing.name();
		} else {
			username = msg.getUser();
			if (username == null || username.isBlank()) {
				username = NicknameGenerator.random();
			}
		}

		// frequency validation: don't join if empty or null
		String freq = msg.getFrequency();
		if (freq == null || freq.isBlank()) {
			return;
		}

		// Get current frequency (for freq switch)
		String currentFreq = frequencyManager.getFrequency(session);

		// Set user to session (on first join)
		if (existing == null) {
			SessionUser user = new SessionUser(
					session.getId(),
					username
			);
			session.getAttributes().put("user", user);
		}

		// If already on this frequency, do nothing
		if (currentFreq != null && currentFreq.equals(freq)) {
			return;
		}

		// First send SELF → client sets selfUser (on every join/switch)
		ChatMessage selfMsg = new ChatMessage();
		selfMsg.setType(MessageType.SELF);
		selfMsg.setUser(username);
		selfMsg.setFrequency(freq);
		selfMsg.setTimestamp(System.currentTimeMillis());

		String json = mapper.writeValueAsString(selfMsg);
		session.sendMessage(new TextMessage(json));

		// If on another frequency, leave it first
		if (currentFreq != null) {
			frequencyManager.removeSession(session);
		}

		// Join new frequency → SYSTEM + USERS will be broadcast
		frequencyManager.joinFrequency(freq, session, username);
		
		// Send user list directly to the newly joined session
		frequencyManager.sendUsersToSession(freq, session);
    }


    private void handleMessage(WebSocketSession session, ChatMessage msg) throws Exception {

        SessionUser user =
                (SessionUser) session.getAttributes().get("user");

        if (user == null) {
            logger.warn("❌ User not found in session");
            return;
        }

        String sessionId = session.getId();
        long now = System.currentTimeMillis();

        // moderation: mute check
        Long muteEnd = mutedUntil.get(sessionId);
        if (muteEnd != null) {
            if (now < muteEnd) {
                long remaining = (muteEnd - now) / 1000;
                ChatMessage blocked = new ChatMessage();
                blocked.setType(MessageType.SYSTEM);
                blocked.setContent("You are muted for " + remaining + " more seconds");
                blocked.setTimestamp(now);
                String json = mapper.writeValueAsString(blocked);
                session.sendMessage(new TextMessage(json));
                return;
            } else {
                mutedUntil.remove(sessionId);
            }
        }

        // moderation: empty message + keyword / regex filter
        String content = msg.getContent();
        if (content == null || content.trim().isEmpty()) {
            return;
        }
        boolean bad = bannedPatterns.stream().anyMatch(p -> p.matcher(content).find());
        if (bad) {
            long until = now + MUTE_DURATION_MS;
            mutedUntil.put(sessionId, until);

            ChatMessage warn = new ChatMessage();
            warn.setType(MessageType.SYSTEM);
            warn.setContent("Message blocked by moderation. You are muted for 10 seconds.");
            warn.setTimestamp(now);
            String json = mapper.writeValueAsString(warn);
            session.sendMessage(new TextMessage(json));
            return;
        }

        // rate limiting: max 3 messages per second per user
        Deque<Long> times = messageTimestamps.computeIfAbsent(sessionId, k -> new ArrayDeque<>());
        synchronized (times) {
            // clean old timestamps
            while (!times.isEmpty() && now - times.peekFirst() > WINDOW_MS) {
                times.pollFirst();
            }
            if (times.size() >= MAX_MSG_PER_SECOND) {
                // send SYSTEM: Slow down only to this user
                ChatMessage slow = new ChatMessage();
                slow.setType(MessageType.SYSTEM);
                slow.setContent("Slow down");
                slow.setTimestamp(now);
                String json = mapper.writeValueAsString(slow);
                session.sendMessage(new TextMessage(json));
                return;
            }
            times.addLast(now);
        }

        // CRITICAL: set user + frequency + timestamp
        msg.setUser(user.name());
        String frequency = frequencyManager.getFrequency(session);
        msg.setFrequency(frequency);
        msg.setTimestamp(now);

        if (frequency != null) {
            frequencyManager.broadcast(msg);
        }
    }


    @Override
    public void afterConnectionClosed(@NonNull WebSocketSession session,
                                      @NonNull org.springframework.web.socket.CloseStatus status) {
        frequencyManager.removeSession(session);
        messageTimestamps.remove(session.getId());
    }
}
