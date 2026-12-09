package com.example.demo.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Canonical structured dataset shared by the SQL and Qdrant seed loaders. */
public final class SimulatedCompanyReportDataset {

    public record Entry(
            String reportId,
            LocalDate date,
            String authorUid,
            String author,
            String role,
            String roleAccess,
            String projectId,
            String projectName,
            List<StructuredTask> tasks) {
        public Entry {
            tasks = List.copyOf(tasks);
        }

        public StructuredReport toStructuredReport() {
            return new StructuredReport(reportId, date, author, role, projectId, roleAccess, tasks, authorUid);
        }

        public String searchableContent() {
            String taskDetails = tasks.stream()
                    .map(task -> "%s（%d%%，%s%s）".formatted(
                            task.taskName(), task.progressPercent(), task.priority(),
                            task.blocked() ? "，卡關：" + task.blockerNote() : ""))
                    .collect(java.util.stream.Collectors.joining("\n"));
            return """
                    日報編號: %s
                    日期: %s
                    撰寫人: %s
                    職稱: %s
                    專案代碼: %s
                    專案: %s
                    任務進度:
                    %s
                    """.formatted(reportId, date, author, role, projectId, projectName, taskDetails);
        }
    }

    private static final Set<String> ALLOWED_ROLE_ACCESS = Set.of("PUBLIC", "DEVELOPER", "MANAGER");

    private SimulatedCompanyReportDataset() {}

    public static List<Entry> read(InputStream input, ObjectMapper objectMapper) throws IOException {
        JsonNode root = objectMapper.readTree(input);
        if (root == null || !root.isArray()) {
            throw new IllegalStateException("Simulated company reports must be a JSON array");
        }

        List<Entry> entries = new ArrayList<>();
        for (JsonNode report : root) {
            String reportId = requiredText(report, "report_id");
            LocalDate date;
            try {
                date = LocalDate.parse(requiredText(report, "date"));
            } catch (DateTimeParseException exception) {
                throw new IllegalStateException("Invalid report date for " + reportId, exception);
            }
            String authorUid = requiredText(report, "author_uid");
            String author = requiredText(report, "author");
            String role = requiredText(report, "role");
            String roleAccess = requiredText(report, "role_access");
            if (!ALLOWED_ROLE_ACCESS.contains(roleAccess)) {
                throw new IllegalStateException("Invalid role_access for " + reportId + ": " + roleAccess);
            }
            String projectId = requiredText(report, "project_id");
            String projectName = requiredText(report, "project");
            JsonNode taskNodes = report.get("tasks");
            if (taskNodes == null || !taskNodes.isArray() || taskNodes.isEmpty()) {
                throw new IllegalStateException("Report " + reportId + " must contain at least one task");
            }

            List<StructuredTask> tasks = new ArrayList<>();
            for (JsonNode task : taskNodes) {
                String taskName = requiredText(task, "task_name");
                JsonNode progress = task.get("progress_percent");
                if (progress == null || !progress.canConvertToInt()
                        || progress.intValue() < 0 || progress.intValue() > 100) {
                    throw new IllegalStateException("Invalid progress_percent in " + reportId + ": " + taskName);
                }
                TaskPriority priority;
                try {
                    priority = TaskPriority.valueOf(requiredText(task, "priority").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException exception) {
                    throw new IllegalStateException("Invalid task priority in " + reportId + ": " + taskName, exception);
                }
                boolean blocked = task.path("blocked").asBoolean(false);
                String blockerNote = task.hasNonNull("blocker_note") ? task.get("blocker_note").asText() : null;
                if (blocked && (blockerNote == null || blockerNote.isBlank())) {
                    throw new IllegalStateException("Blocked task has no blocker_note in " + reportId + ": " + taskName);
                }
                tasks.add(new StructuredTask(taskName, progress.intValue(), priority, blocked, blockerNote));
            }
            entries.add(new Entry(reportId, date, authorUid, author, role, roleAccess,
                    projectId, projectName, tasks));
        }
        return List.copyOf(entries);
    }

    private static String requiredText(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalStateException("Missing or blank field: " + field);
        }
        return value.asText().trim();
    }
}
