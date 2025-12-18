package io.github.kerimcatalbas.freqchat.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Redis'ten gelen chat mesajlarını dinler ve
 * bu instance'taki ilgili frekanstaki WS session'larına iletir.
 */
@Component
public class RedisChatSubscriber implements MessageListener {

	private final ObjectMapper mapper = new ObjectMapper();

	// FrequencyManager içindeki local map'lere erişmemiz gerekiyor.
	// Basit çözüm: FrequencyManager'ı enjekte edip public helper metodları kullanmak.
	private final FrequencyManager frequencyManager;

	public RedisChatSubscriber(
			RedisMessageListenerContainer container,
			ChannelTopic chatTopic,
			FrequencyManager frequencyManager
	) {
		this.frequencyManager = frequencyManager;
		// Bu subscriber'ı topic'e register et
		container.addMessageListener(this, chatTopic);
	}

	@Override
	public void onMessage(Message message, byte[] pattern) {
		try {
			String json = new String(message.getBody(), StandardCharsets.UTF_8);
			ChatMessage chat = mapper.readValue(json, ChatMessage.class);
			String freq = chat.getFrequency();
			if (freq == null) {
				return;
			}

			// ilgili frekanstaki local WS session'larına gönder
			Set<WebSocketSession> sessions = frequencyManager.getLocalSessions(freq);
			if (sessions == null) return;

			for (WebSocketSession session : sessions) {
				try {
					session.sendMessage(new TextMessage(json));
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}


