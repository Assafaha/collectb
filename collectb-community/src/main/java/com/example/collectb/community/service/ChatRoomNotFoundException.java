package com.example.collectb.community.service;

/** The brand does not exist or has no room; the two are not told apart. */
public class ChatRoomNotFoundException extends RuntimeException {

	public ChatRoomNotFoundException() {
		super("Room not found");
	}
}
