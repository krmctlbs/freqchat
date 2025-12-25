package io.github.kerimcatalbas.freqchat.core;

public class ChatMessage {

    private MessageType type;
    private String frequency;
    private String user;
    private String content;
	private java.util.List<String> users;
	private Long timestamp;

    public MessageType getType() {
        return type;
    }

    public void setType(MessageType type) {
        this.type = type;
    }

    public String getFrequency() {
        return frequency;
    }

    public void setFrequency(String frequency) {
        this.frequency = frequency;
    }

    public String getUser() {
        return user;
    }

    public void setUser(String user) {
        this.user = user;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

	/**
	 * Used by Jackson for JSON serialization.
	 */
	@SuppressWarnings("unused")
	public java.util.List<String> getUsers() {
		return users;
	}

	public void setUsers(java.util.List<String> users) {
		this.users = users;
	}

	/**
	 * Used by Jackson for JSON serialization.
	 */
	@SuppressWarnings("unused")
	public Long getTimestamp() {
		return timestamp;
	}

	public void setTimestamp(Long timestamp) {
		this.timestamp = timestamp;
	}
}
