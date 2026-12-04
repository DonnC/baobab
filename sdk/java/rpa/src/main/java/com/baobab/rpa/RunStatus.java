package com.baobab.rpa;

import java.util.*;

/** Detached status view, including the last URL explicitly reported by bot code. */
public record RunStatus(String id, String state, String step, String currentUrl, long revision,
                        Map<String,Object> checkpoint, Map<String,Object> data, Map<String,Object> input,
                        Map<String,Map<String,Object>> outputs) {
    @SuppressWarnings("unchecked") public static RunStatus from(Map<String,Object> run) {
        var checkpoint=(Map<String,Object>)run.getOrDefault("checkpoint",Map.of());
        var outputs=(Map<String,Map<String,Object>>)run.getOrDefault("outputs",Map.of());
        String url=checkpoint.get("url") instanceof String value ? value : null;
        if (url==null) for (var output:outputs.values()) if (output.get("url") instanceof String value) url=value;
        return new RunStatus((String)run.get("id"),(String)run.get("state"),(String)run.get("node"),url,
            ((Number)run.getOrDefault("revision",0L)).longValue(),JsonSnapshot.copy(checkpoint),
            JsonSnapshot.copy((Map<String,Object>)run.getOrDefault("data",Map.of())),
            JsonSnapshot.copy((Map<String,Object>)run.getOrDefault("input",Map.of())),JsonSnapshot.copy(outputs));
    }
}
