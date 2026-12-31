package com.baobab.core.report;

import java.time.Instant;
import java.util.List;

import org.springframework.lang.Nullable;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Who a report schedule's file goes to, and how its last runs went, as {@code Baobab.reports().delivery(schedule, runs)}
 * gives them to someone who may read the schedule.
 *
 * @param rules       the enabled Report sent rules that send this schedule; empty when the reader may not read
 *                    Notification Rules, in which case {@code hiddenRules} counts them
 * @param hiddenRules rules that send it which the reader may not see
 * @param runs        the last runs, newest first
 */
public record ScheduleDelivery(@JsonProperty("rules") List<Rule> rules, @JsonProperty("hidden_rules") int hiddenRules,
        @JsonProperty("runs") List<Run> runs) {

    public ScheduleDelivery {
        rules = List.copyOf(rules);
        runs = List.copyOf(runs);
    }

    /**
     * A rule that sends the schedule.
     *
     * @param name       the Notification Rule's record name, to open it
     * @param ruleName   its title
     * @param recipients who it names, one entry each, as the rule writes them ({@code role:Manager}, {@code user:…})
     * @param channels   how it sends; empty means the Baobab inbox only
     */
    public record Rule(@JsonProperty("name") String name, @JsonProperty("rule_name") String ruleName,
            @JsonProperty("recipients") List<String> recipients, @JsonProperty("channels") List<String> channels) {
        public Rule {
            recipients = List.copyOf(recipients);
            channels = List.copyOf(channels);
        }
    }

    /**
     * One run.
     *
     * @param at     when it finished
     * @param result what happened, in words ("Sent by 1 rule to 4 people", "No rows, not sent")
     * @param rows   the rows in the file
     * @param file   the file's id, only when the reader may open it
     * @param runAs  the person the schedule ran as
     * @param scope  {@code person} or {@code workspace}
     */
    public record Run(@JsonProperty("at") Instant at, @JsonProperty("result") String result, @JsonProperty("rows") @Nullable Long rows,
            @JsonProperty("file") @Nullable String file, @JsonProperty("run_as") @Nullable String runAs,
            @JsonProperty("scope") @Nullable String scope) {
    }
}
