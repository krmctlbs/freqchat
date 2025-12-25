package io.github.kerimcatalbas.freqchat.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class FrequencyManager {

    private static final Logger logger = LoggerFactory.getLogger(FrequencyManager.class);
    private final ObjectMapper mapper = new ObjectMapper();
	private final StringRedisTemplate redisTemplate;
	private final ChannelTopic chatTopic;

	// frequency -> sessions (local, only WebSocket connections in this instance)
	private final Map<String, Set<WebSocketSession>> frequencies = new ConcurrentHashMap<>();

	// session -> username
	private final Map<WebSocketSession, String> users = new ConcurrentHashMap<>();

	// session -> frequency
	private final Map<WebSocketSession, String> sessionFrequencies = new ConcurrentHashMap<>();

	// frequency -> usernames (user list)
	private final Map<String, Set<String>> frequencyUsers = new ConcurrentHashMap<>();

    public FrequencyManager(StringRedisTemplate redisTemplate, ChannelTopic chatTopic) {
		this.redisTemplate = redisTemplate;
		this.chatTopic = chatTopic;
	}

    public void joinFrequency(String freq, WebSocketSession session, String username) {
        frequencies
                .computeIfAbsent(freq, k -> ConcurrentHashMap.newKeySet())
                .add(session);

        users.put(session, username);
        sessionFrequencies.put(session, freq);

        broadcastSystem(freq, username + " joined " + freq);

		// update user list
		frequencyUsers
				.computeIfAbsent(freq, k -> ConcurrentHashMap.newKeySet())
				.add(username);
		broadcastUsers(freq);
    }

    public void broadcast(ChatMessage message) {
		// Convert message to JSON and publish to Redis
		try {
			String json = mapper.writeValueAsString(message);
			redisTemplate.convertAndSend(chatTopic.getTopic(), json);
		} catch (Exception e) {
			logger.error("Error broadcasting message to Redis", e);
		}
    }

    public void removeSession(WebSocketSession session) {
        String freq = sessionFrequencies.remove(session);
        String username = users.remove(session);

        if (freq == null || username == null) return;

        // First, send SYSTEM left + USERS update to everyone (including the one leaving)
		broadcastSystem(freq, username + " left " + freq);

		// Remove from frequency user list
		Set<String> userSet = frequencyUsers.get(freq);
		if (userSet != null) {
			userSet.remove(username);
			if (userSet.isEmpty()) {
				frequencyUsers.remove(freq);
			}
		}
		broadcastUsers(freq);

		// Finally, clean up session lists
		Set<WebSocketSession> sessions = frequencies.get(freq);
		if (sessions != null) {
			sessions.remove(session);

			if (sessions.isEmpty()) {
				frequencies.remove(freq);
				frequencyUsers.remove(freq);
			}
		}
    }

	private void broadcastSystem(String freq, String content) {
		ChatMessage msg = new ChatMessage();
		msg.setType(MessageType.SYSTEM);
		msg.setContent(content);
		msg.setFrequency(freq);
		msg.setTimestamp(System.currentTimeMillis());
		broadcast(msg);
	}

	private void broadcastUsers(String freq) {
		Set<String> userSet = frequencyUsers.get(freq);
		if (userSet == null) return;

		List<String> list = new ArrayList<>(userSet);

		ChatMessage msg = new ChatMessage();
		msg.setType(MessageType.USERS);
		msg.setFrequency(freq);
		msg.setUsers(list);
		msg.setTimestamp(System.currentTimeMillis());

		broadcast(msg);
	}

	/**
	 * Gets the username for a given session.
	 * May be used for future features or debugging.
	 */
	@SuppressWarnings("unused")
    public String getUsername(WebSocketSession session) {
        return users.get(session);
    }

    public String getFrequency(WebSocketSession session) {
        return sessionFrequencies.get(session);
    }

	// Expose local session set for Redis subscriber to use
	public Set<WebSocketSession> getLocalSessions(String freq) {
		return frequencies.get(freq);
	}

	/**
	 * Sends the current user list directly to a specific session.
	 * Used when a user joins to ensure they get the user list immediately.
	 */
	public void sendUsersToSession(String freq, WebSocketSession session) {
		Set<String> userSet = frequencyUsers.get(freq);
		if (userSet == null) return;

		List<String> list = new ArrayList<>(userSet);

		ChatMessage msg = new ChatMessage();
		msg.setType(MessageType.USERS);
		msg.setFrequency(freq);
		msg.setUsers(list);
		msg.setTimestamp(System.currentTimeMillis());

		try {
			String json = mapper.writeValueAsString(msg);
			session.sendMessage(new TextMessage(json));
		} catch (Exception e) {
			logger.error("Error sending users list to session", e);
		}
	}
}
