package com.example.collectb.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.collectb.collector.service.NicknameService;
import com.example.collectb.community.service.ChatBlockService;
import com.example.collectb.community.service.ChatMessageService;
import com.example.collectb.community.service.ChatReportService;
import com.example.collectb.community.service.ChatRoomService;
import com.example.collectb.community.web.ChatController;

/** The community is off unless somebody switches it on. */
class ChatSwitchTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withBean(ChatRoomService.class, () -> mock(ChatRoomService.class))
			.withBean(ChatMessageService.class, () -> mock(ChatMessageService.class))
			.withBean(ChatReportService.class, () -> mock(ChatReportService.class))
			.withBean(ChatBlockService.class, () -> mock(ChatBlockService.class))
			.withBean(NicknameService.class, () -> mock(NicknameService.class))
			.withUserConfiguration(ChatController.class);

	@Test
	void thereAreNoEndpointsUnlessSwitchedOn() {
		runner.run(context -> assertThat(context).doesNotHaveBean(ChatController.class));
		runner.withPropertyValues("collectb.community.enabled=false")
				.run(context -> assertThat(context).doesNotHaveBean(ChatController.class));
		runner.withPropertyValues("collectb.community.enabled=true")
				.run(context -> assertThat(context).hasSingleBean(ChatController.class));
	}
}
