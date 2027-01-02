package com.example.botsdemo.ai;

/**
 * One move the model chooses: {@code fill} a field with a value, {@code click} a button, {@code done} when the goal is
 * reached, or {@code give_up} when it can't be. {@code reason} says why, for the run's record.
 */
public record PageAction(String action, String target, String value, String reason) {}
