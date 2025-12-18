package io.github.kerimcatalbas.freqchat.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class FrequencyManager {

    private final ObjectMapper mapper = new ObjectMapper();
	private final StringRedisTemplate redisTemplate;
	private final ChannelTopic chatTopic;

	// frequency -> sessions (local, sadece bu instance'taki WS bağlantıları)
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

    public void broadcast(String freq, ChatMessage message) {
		// Mesajı JSON'a çevirip Redis'e publish et
		try {
			String json = mapper.writeValueAsString(message);
			redisTemplate.convertAndSend(chatTopic.getTopic(), json);
		} catch (Exception e) {
			e.printStackTrace();
		}
    }

    public void removeSession(WebSocketSession session) {
        String freq = sessionFrequencies.remove(session);
        String username = users.remove(session);

        if (freq == null || username == null) return;

        // önce herkes (ayrılan dahil) için SYSTEM left + USERS güncellemesi gönder
		broadcastSystem(freq, username + " left " + freq);

		// frequency user list'ten çıkar
		Set<String> userSet = frequencyUsers.get(freq);
		if (userSet != null) {
			userSet.remove(username);
			if (userSet.isEmpty()) {
				frequencyUsers.remove(freq);
			}
		}
		broadcastUsers(freq);

		// en son session listelerini temizle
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
		broadcast(freq, msg);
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

		broadcast(freq, msg);
	}

    public String getUsername(WebSocketSession session) {
        return users.get(session);
    }

    public String getFrequency(WebSocketSession session) {
        return sessionFrequencies.get(session);
    }

	// Redis subscriber'ın kullanabilmesi için local session set'ini expose ediyoruz
	public Set<WebSocketSession> getLocalSessions(String freq) {
		return frequencies.get(freq);
	}
}
