package com.example.collectb.web;

import java.nio.charset.StandardCharsets;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Sends every text the API answers with as plain text (SEC-04). Error messages can repeat what the caller sent; without
 * this a browser that follows a crafted link and asks for HTML would get the message as a page and run what is in it.
 * JSON, and a type the endpoint sets itself, stay as they are.
 */
@ControllerAdvice
class PlainTextAnswers implements ResponseBodyAdvice<Object> {

	private static final MediaType PLAIN = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

	@Override
	public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
		return StringHttpMessageConverter.class.isAssignableFrom(converterType);
	}

	@Override
	public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selected,
			Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request,
			ServerHttpResponse response) {
		if (response.getHeaders().getContentType() == null && !MediaType.APPLICATION_JSON.includes(selected)) {
			response.getHeaders().setContentType(PLAIN);
		}
		return body;
	}
}
