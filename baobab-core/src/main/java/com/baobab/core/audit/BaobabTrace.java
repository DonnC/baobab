package com.baobab.core.audit;

import com.baobab.core.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What is recorded under a reference, as the current user may read it.
 *
 * @param reference the reference or error code searched for, written the standard way
 * @param code what the error code searched for means, or null
 * @param exceptions exception log entries, newest first, each with its {@code issue} reference
 * @param activity activity, oldest first; {@code installation} marks events outside any workspace, such as a failed sign-in
 */
public record BaobabTrace(String reference, @Nullable ErrorCode code, List<Map<String, Object>> exceptions, List<Map<String, Object>> activity) {
}
