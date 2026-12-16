package com.baobab.core.audit;

import java.util.List;
import java.util.Map;

/**
 * What is recorded under a reference, as the current user may read it.
 *
 * @param reference the reference searched for, written the standard way
 * @param exceptions exception log entries, newest first, each with its {@code issue} reference
 * @param activity activity, oldest first; {@code installation} marks events outside any workspace, such as a failed sign-in
 */
public record BaobabTrace(String reference, List<Map<String, Object>> exceptions, List<Map<String, Object>> activity) {
}
