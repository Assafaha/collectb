package com.example.collectb.collector.service;

/** The nickname does not have an allowed form. */
public class InvalidNicknameException extends RuntimeException {

	public InvalidNicknameException() {
		super("A nickname has 3 to 20 characters: letters A to Z, digits and underscore");
	}
}
