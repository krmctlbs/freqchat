package io.github.kerimcatalbas.freqchat.ws;



import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kerimcatalbas.freqchat.core.ChatMessage;
import io.github.kerimcatalbas.freqchat.core.FrequencyManager;
import io.github.kerimcatalbas.freqchat.core.MessageType;
import io.github.kerimcatalbas.freqchat.core.NicknameGenerator;
import io.github.kerimcatalbas.freqchat.core.SessionUser;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final FrequencyManager frequencyManager;
    private final ObjectMapper mapper = new ObjectMapper();

    // rate limit: user -> timestamps
	private final Map<String, Deque<Long>> messageTimestamps = new ConcurrentHashMap<>();
	private static final int MAX_MSG_PER_SECOND = 3;
	private static final long WINDOW_MS = 1000L;

	// moderation: user -> mute bitiş zamanı (ms)
	private final Map<String, Long> mutedUntil = new ConcurrentHashMap<>();
	private static final long MUTE_DURATION_MS = 10_000L;

	// Basit keyword/regex listesi (Türkçe + İngilizce yaygın küfürler)
	// Not: Prod ortamda bu listeyi config'ten beslemek daha doğru olur.
	private final List<Pattern> bannedPatterns = List.of(
			// English
			Pattern.compile("\\bass\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\basshole\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bshit\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bfuck\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bfucking\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bmotherfucker\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bson of a bitch\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bbitch\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bslut\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bdick\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\bcock\\b", Pattern.CASE_INSENSITIVE),

			// Turkish (çeşitli varyasyonlar)
			Pattern.compile("\\bamk\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("\\baq\\b", Pattern.CASE_INSENSITIVE),
			Pattern.compile("orospu", Pattern.CASE_INSENSITIVE),
			Pattern.compile("piç", Pattern.CASE_INSENSITIVE),
			Pattern.compile("s\\s*k\\s*i\\s*m", Pattern.CASE_INSENSITIVE), // s*k*m varyasyonları
			Pattern.compile("sikerim", Pattern.CASE_INSENSITIVE),
			Pattern.compile("siktir", Pattern.CASE_INSENSITIVE),
			Pattern.compile("yarrak", Pattern.CASE_INSENSITIVE),
			Pattern.compile("gavur", Pattern.CASE_INSENSITIVE), // isteğe göre kaldırılabilir
			Pattern.compile("salak", Pattern.CASE_INSENSITIVE),
			Pattern.compile("aptal", Pattern.CASE_INSENSITIVE)
	);

    public ChatWebSocketHandler(FrequencyManager frequencyManager) {
        this.frequencyManager = frequencyManager;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        try {
            ChatMessage msg =
                    mapper.readValue(message.getPayload(), ChatMessage.class);

            if (msg.getType() == MessageType.JOIN) {
                handleJoin(session, msg);
            } else if (msg.getType() == MessageType.MSG) {
                handleMessage(session, msg);
            }

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void handleJoin(WebSocketSession session, ChatMessage msg) throws Exception {
		// mevcut kullanıcıyı al (varsa)
		SessionUser existing =
				(SessionUser) session.getAttributes().get("user");

		String username;
		if (existing != null) {
			username = existing.getName();
		} else {
			username = msg.getUser();
			if (username == null || username.isBlank()) {
				username = NicknameGenerator.random();
			}
		}

		// frequency validation: boş veya null ise join etme
		String freq = msg.getFrequency();
		if (freq == null || freq.isBlank()) {
			return;
		}

		// mevcut frekansı al (freq switch için)
		String currentFreq = frequencyManager.getFrequency(session);

		// session'a user'ı set et (ilk join'de)
		if (existing == null) {
			SessionUser user = new SessionUser(
					session.getId(),
					username
			);
			session.getAttributes().put("user", user);
		}

		// eğer zaten bu frekanstaysak, hiçbir şey yapma
		if (currentFreq != null && currentFreq.equals(freq)) {
			return;
		}

		// önce SELF gönder → client selfUser'ı set etsin (her join/switch'te)
		ChatMessage selfMsg = new ChatMessage();
		selfMsg.setType(MessageType.SELF);
		selfMsg.setUser(username);
		selfMsg.setFrequency(freq);
		selfMsg.setTimestamp(System.currentTimeMillis());

		String json = mapper.writeValueAsString(selfMsg);
		session.sendMessage(new TextMessage(json));

		// eğer başka bir frekanstaysak önce oradan çık
		if (currentFreq != null && !currentFreq.equals(freq)) {
			frequencyManager.removeSession(session);
		}

		// yeni frekansa join → SYSTEM + USERS broadcast edilsin
		frequencyManager.joinFrequency(freq, session, username);
    }


    private void handleMessage(WebSocketSession session, ChatMessage msg) throws Exception {

        SessionUser user =
                (SessionUser) session.getAttributes().get("user");

        if (user == null) {
            System.out.println("❌ User not found in session");
            return;
        }

        String sessionId = session.getId();
        long now = System.currentTimeMillis();

        // moderation: mute kontrolü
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

        // moderation: boş mesaj + keyword / regex filtresi
        String content = msg.getContent();
        if (content == null || content.trim().isEmpty()) {
            return;
        }
        if (content != null) {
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
        }

        // rate limiting: user başına saniyede max 3 mesaj
        Deque<Long> times = messageTimestamps.computeIfAbsent(sessionId, k -> new ArrayDeque<>());
        synchronized (times) {
            // eski timestamp'leri temizle
            while (!times.isEmpty() && now - times.peekFirst() > WINDOW_MS) {
                times.pollFirst();
            }
            if (times.size() >= MAX_MSG_PER_SECOND) {
                // sadece bu kullanıcıya SYSTEM: Slow down gönder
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

        // 🔴 KRİTİK: user + frequency + timestamp set et
        msg.setUser(user.getName());
        String frequency = frequencyManager.getFrequency(session);
        msg.setFrequency(frequency);
        msg.setTimestamp(now);

        if (frequency != null) {
            frequencyManager.broadcast(frequency, msg);
        }
    }


    @Override
    public void afterConnectionClosed(WebSocketSession session,
                                      org.springframework.web.socket.CloseStatus status) {
        frequencyManager.removeSession(session);
        messageTimestamps.remove(session.getId());
    }
}
