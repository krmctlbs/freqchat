package io.github.kerimcatalbas.freqchat.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Listens to chat messages from Redis and
 * forwards them to relevant frequency WS sessions in this instance.
 */
@Component
public class RedisChatSubscriber implements MessageListener {

	private static final Logger logger = LoggerFactory.getLogger(RedisChatSubscriber.class);
	private final ObjectMapper mapper = new ObjectMapper();

	// We need access to local maps inside FrequencyManager.
	// Simple solution: inject FrequencyManager and use public helper methods.
	private final FrequencyManager frequencyManager;

	public RedisChatSubscriber(
			RedisMessageListenerContainer container,
			ChannelTopic chatTopic,
			FrequencyManager frequencyManager
	) {
		this.frequencyManager = frequencyManager;
		// Register this subscriber to the topic
		container.addMessageListener(this, chatTopic);
	}

	@Override
	public void onMessage(@NonNull Message message, byte[] pattern) {
		try {
			String json = new String(message.getBody(), StandardCharsets.UTF_8);
			ChatMessage chat = mapper.readValue(json, ChatMessage.class);
			String freq = chat.getFrequency();
			if (freq == null) {
				return;
			}

			// Send to local WS sessions on the relevant frequency
			Set<WebSocketSession> sessions = frequencyManager.getLocalSessions(freq);
			if (sessions == null) return;

			for (WebSocketSession session : sessions) {
				try {
					session.sendMessage(new TextMessage(json));
				} catch (Exception e) {
					logger.error("Error sending message to WebSocket session", e);
				}
			}
		} catch (Exception e) {
			logger.error("Error processing Redis message", e);
		}
	}
}


