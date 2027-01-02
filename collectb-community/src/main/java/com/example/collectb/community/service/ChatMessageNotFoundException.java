package com.example.collectb.community.service;

/** The message does not exist or is somebody else's; the two are not told apart. */
public class ChatMessageNotFoundException extends RuntimeException {

	public ChatMessageNotFoundException() {
		super("Message not found");
	}
}
