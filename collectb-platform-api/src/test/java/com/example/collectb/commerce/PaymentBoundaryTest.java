package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.example.collectb.commerce.service.PaymentPort;

/** PK-30: nothing of a payment provider reaches past its adapter. */
class PaymentBoundaryTest {

	@Test
	void thePortSpeaksOnlyItsOwnTypes() {
		for (Method method : PaymentPort.class.getDeclaredMethods()) {
			Stream.concat(Stream.of(method.getParameterTypes()), Stream.of(method.getReturnType()))
					.forEach(type -> assertThat(type.getName()).as(method.getName())
							.matches("java\\..*|com\\.example\\.collectb\\.commerce\\.(service|model)\\..*"));
		}
	}

	@Test
	void noProductionCodeOutsideTheAdapterRefersToIt() throws IOException {
		Path reactor = Path.of("..").toAbsolutePath().normalize();
		try (Stream<Path> modules = Files.list(reactor)) {
			for (Path sources : modules.map(module -> module.resolve("src/main/java")).filter(Files::isDirectory)
					.toList()) {
				try (Stream<Path> files = Files.walk(sources)) {
					for (Path file : files.filter(f -> f.toString().endsWith(".java"))
							.filter(f -> !f.toString().replace('\\', '/').contains("/commerce/mock/")).toList()) {
						assertThat(Files.readString(file)).as(file.toString())
								.doesNotContain("com.example.collectb.commerce.mock");
					}
				}
			}
		}
	}
}
