package com.baobab.core.shared;

/** One entry of a stream in the shared store: its id (ordered, such as {@code 1767168000000-0}) and its value. */
public record StreamEntry(String id, String value) {
}
