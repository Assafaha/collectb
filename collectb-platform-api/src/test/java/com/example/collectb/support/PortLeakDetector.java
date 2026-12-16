package com.example.collectb.support;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Finds what a port exposes that is neither platform-owned (under a package prefix) nor plain Java value types. Key, network and I/O types count as provider types. */
public final class PortLeakDetector {

	private static final List<String> FORBIDDEN_JAVA = List.of("java.security.", "java.net.", "java.io.", "java.nio.",
			"javax.", "jakarta.");

	private PortLeakDetector() {
	}

	/** Everything reachable from a type's public surface that is neither platform-owned nor plain Java. */
	public static List<String> leaks(Class<?> root, String own) {
		List<String> leaks = new ArrayList<>();
		Set<Class<?>> seen = new HashSet<>();
		Deque<Class<?>> queue = new ArrayDeque<>(List.of(root));
		while (!queue.isEmpty()) {
			Class<?> type = queue.poll();
			if (!seen.add(type)) {
				continue;
			}
			List<Type> used = new ArrayList<>();
			used.add(type.getGenericSuperclass());
			used.addAll(Arrays.asList(type.getGenericInterfaces()));
			for (RecordComponent component : type.getRecordComponents() == null ? new RecordComponent[0]
					: type.getRecordComponents()) {
				used.add(component.getGenericType());
			}
			for (Method method : type.getDeclaredMethods()) {
				if (java.lang.reflect.Modifier.isPrivate(method.getModifiers()) || method.isSynthetic()) {
					continue;
				}
				used.add(method.getGenericReturnType());
				used.addAll(Arrays.asList(method.getGenericParameterTypes()));
				used.addAll(Arrays.asList(method.getGenericExceptionTypes()));
			}
			for (Type t : used) {
				collect(t, type, leaks, queue, own);
			}
		}
		return leaks;
	}

	private static void collect(Type type, Class<?> owner, List<String> leaks, Deque<Class<?>> queue, String own) {
		if (type == null) {
			return;
		}
		if (type instanceof Class<?> clazz) {
			if (clazz.isArray()) {
				collect(clazz.getComponentType(), owner, leaks, queue, own);
			}
			else if (clazz.getName().startsWith(own)) {
				queue.add(clazz);
			}
			else if (clazz.isPrimitive() || (clazz.getName().startsWith("java.")
					&& FORBIDDEN_JAVA.stream().noneMatch(clazz.getName()::startsWith))) {
				// plain Java value types are fine
			}
			else {
				leaks.add(owner.getSimpleName() + " exposes " + clazz.getName());
			}
		}
		else if (type instanceof ParameterizedType parameterized) {
			collect(parameterized.getRawType(), owner, leaks, queue, own);
			for (Type argument : parameterized.getActualTypeArguments()) {
				collect(argument, owner, leaks, queue, own);
			}
		}
		else if (type instanceof GenericArrayType array) {
			collect(array.getGenericComponentType(), owner, leaks, queue, own);
		}
		else if (type instanceof WildcardType wildcard) {
			for (Type bound : wildcard.getUpperBounds()) {
				collect(bound, owner, leaks, queue, own);
			}
		}
		else if (type instanceof TypeVariable<?> variable) {
			for (Type bound : variable.getBounds()) {
				collect(bound, owner, leaks, queue, own);
			}
		}
	}

}
