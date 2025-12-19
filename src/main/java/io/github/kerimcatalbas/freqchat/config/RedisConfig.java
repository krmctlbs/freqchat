package io.github.kerimcatalbas.freqchat.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration
public class RedisConfig {

	@Bean
	public RedisConnectionFactory redisConnectionFactory(
			@Value("${spring.redis.host:localhost}") String host,
			@Value("${spring.redis.port:6379}") int port,
			@Value("${spring.redis.username:}") String username,
			@Value("${spring.redis.password:}") String password
	) {
		RedisStandaloneConfiguration config = new RedisStandaloneConfiguration();
		config.setHostName(host);
		config.setPort(port);
		if (username != null && !username.isBlank()) {
			config.setUsername(username);
		}
		if (password != null && !password.isBlank()) {
			config.setPassword(password);
		}
		return new LettuceConnectionFactory(config);
	}

	@Bean
	public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
		return new StringRedisTemplate(connectionFactory);
	}

	@Bean
	public RedisMessageListenerContainer redisMessageListenerContainer(
			RedisConnectionFactory connectionFactory
	) {
		RedisMessageListenerContainer container = new RedisMessageListenerContainer();
		container.setConnectionFactory(connectionFactory);
		return container;
	}

	@Bean
	public ChannelTopic chatTopic() {
		// We'll collect all frequency messages in a single topic,
		// the payload already carries the frequency information.
		return new ChannelTopic("freqchat:messages");
	}
}


