package com.example.demo.report;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

/** Field-limited handover projection returned to an approved delegate. */
public record DelegatedHandoverSummary(
        List<DelegatedTask> tasks, List<ProgressPoint> progressTrend) implements HandoverView {

    private static final Pattern PERSONAL_LEAVE =
            Pattern.compile("請假|休假|特休|年假|病假|事假|喪假|婚假|育嬰假|產假|陪產假|照顧假|leave",
                    Pattern.CASE_INSENSITIVE);

    public DelegatedHandoverSummary {
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
        progressTrend = progressTrend == null ? List.of() : List.copyOf(progressTrend);
    }

    public DelegatedHandoverSummary(List<DelegatedTask> tasks) {
        this(tasks, List.of());
    }

    public record DelegatedTask(
            @JsonProperty("project_id") String projectId,
            @JsonProperty("task_name") String taskName,
            @JsonProperty("progress_percent") int progressPercent,
            TaskPriority priority,
            @JsonProperty("blocker") String blocker) {
    }

    public record ProgressPoint(
            @JsonProperty("projectId") String projectId,
            @JsonProperty("date") LocalDate date,
            @JsonProperty("progress") double progress,
            @JsonProperty("taskName") String taskName) {
    }

    static boolean containsPersonalLeaveDetails(String taskName, String blocker) {
        return (taskName != null && PERSONAL_LEAVE.matcher(taskName).find())
                || (blocker != null && PERSONAL_LEAVE.matcher(blocker).find());
    }
}
