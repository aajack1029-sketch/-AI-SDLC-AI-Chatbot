package com.example.demo.report;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Maintains a separate Qdrant index containing only delegated handover task fields. */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 1)
public class HandoverTaskVectorIndexer implements CommandLineRunner {

    private static final List<String> DEVELOPER_ACCESS = List.of("DEVELOPER", "PUBLIC");
    private static final int SEARCH_LIMIT = 50;

    private final DailyReportSqlRepository repository;
    private final VectorStore vectorStore;

    public HandoverTaskVectorIndexer(
            DailyReportSqlRepository repository,
            @Qualifier("handoverTaskVectorStore") VectorStore vectorStore) {
        this.repository = repository;
        this.vectorStore = vectorStore;
    }

    @Override
    public void run(String... args) {
        Map<String, List<DailyReportSqlRepository.TaskRow>> reports = new LinkedHashMap<>();
        for (DailyReportSqlRepository.TaskRow row : repository.findAllTaskRows()) {
            reports.computeIfAbsent(row.reportId(), ignored -> new ArrayList<>()).add(row);
        }
        for (List<DailyReportSqlRepository.TaskRow> report : reports.values()) {
            try {
                replaceReportProjection(report);
            } catch (HttpClientErrorException.TooManyRequests exception) {
                log.warn(
                        "Embedding quota reached while indexing report {}; remaining handover vectors were skipped. "
                                + "The backend will continue, but semantic search may be incomplete until indexing succeeds.",
                        report.get(0).reportId());
                break;
            }
        }
    }

    public void indexReport(String reportId) {
        List<DailyReportSqlRepository.TaskRow> rows = repository.findTaskRowsByReportId(reportId);
        if (rows.isEmpty()) {
            vectorStore.delete(List.of(vectorId(reportId)));
            return;
        }
        replaceReportProjection(rows);
    }

    /**
     * Searches only sanitized documents. SQL still applies the same author, role, project and exact date
     * windows before any result is returned to the caller.
     */
    public List<String> findRelevantReportIds(
            String query,
            String author,
            List<HandoverDelegationRepository.DelegationScope> scopes,
            LocalDate from,
            LocalDate to) {
        if (!StringUtils.hasText(query) || scopes == null || scopes.isEmpty() || from.isAfter(to)) {
            return List.of();
        }

        FilterExpressionBuilder expressions = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op scopeFilter = null;
        for (HandoverDelegationRepository.DelegationScope scope : scopes) {
            LocalDate start = scope.startDate().isAfter(from) ? scope.startDate() : from;
            LocalDate end = scope.endDate().isBefore(to) ? scope.endDate() : to;
            if (start.isAfter(end)) {
                continue;
            }
            FilterExpressionBuilder.Op range = expressions.and(
                    expressions.gte("report_epoch_day", start.toEpochDay()),
                    expressions.lte("report_epoch_day", end.toEpochDay()));
            FilterExpressionBuilder.Op projectAndDate =
                    expressions.and(expressions.eq("project", scope.projectId()), range);
            scopeFilter = scopeFilter == null
                    ? projectAndDate
                    : expressions.or(scopeFilter, projectAndDate);
        }
        if (scopeFilter == null) {
            return List.of();
        }

        FilterExpressionBuilder.Op roleFilter = expressions.or(
                expressions.eq("role_access", DEVELOPER_ACCESS.get(0)),
                expressions.eq("role_access", DEVELOPER_ACCESS.get(1)));
        FilterExpressionBuilder.Op filter = expressions.and(
                expressions.eq("author", author),
                expressions.and(roleFilter, scopeFilter));
        List<Document> documents = vectorStore.similaritySearch(SearchRequest.builder()
                .query(query)
                .topK(SEARCH_LIMIT)
                .similarityThreshold(0.0)
                .filterExpression(filter.build())
                .build());
        if (documents == null) {
            throw new IllegalStateException("Qdrant returned no search result collection");
        }

        return documents.stream()
                .filter(document -> document != null && isWithinScopes(document, author, scopes, from, to))
                .map(document -> document.getMetadata().get("report_id"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .distinct()
                .toList();
    }

    private void replaceReportProjection(List<DailyReportSqlRepository.TaskRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        DailyReportSqlRepository.TaskRow first = rows.get(0);
        String id = vectorId(first.reportId());
        vectorStore.delete(List.of(id));
        List<DailyReportSqlRepository.TaskRow> safeRows = rows.stream()
                .filter(row -> StringUtils.hasText(row.projectId()))
                .filter(row -> !DelegatedHandoverSummary.containsPersonalLeaveDetails(
                        row.taskName(), row.blockerNote()))
                .toList();
        if (safeRows.isEmpty()) {
            return;
        }

        StringBuilder text = new StringBuilder();
        for (DailyReportSqlRepository.TaskRow row : safeRows) {
            text.append("project_id: ").append(row.projectId())
                    .append("\ntask_name: ").append(row.taskName())
                    .append("\nprogress_percent: ").append(row.progressPercent())
                    .append("\npriority: ").append(row.priority());
            if (StringUtils.hasText(row.blockerNote())) {
                text.append("\nblocker: ").append(row.blockerNote());
            }
            text.append("\n\n");
        }
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("report_id", first.reportId());
        metadata.put("author", first.author());
        metadata.put("role_access", first.roleAccess());
        metadata.put("project", first.projectId());
        metadata.put("date", first.reportDate().format(DateTimeFormatter.ISO_LOCAL_DATE));
        metadata.put("report_epoch_day", first.reportDate().toEpochDay());
        vectorStore.add(List.of(new Document(id, text.toString().trim(), metadata)));
    }

    private static boolean isWithinScopes(
            Document document,
            String author,
            List<HandoverDelegationRepository.DelegationScope> scopes,
            LocalDate from,
            LocalDate to) {
        Map<String, Object> metadata = document.getMetadata();
        if (!author.equals(metadata.get("author"))
                || !(metadata.get("project") instanceof String project)
                || !(metadata.get("report_epoch_day") instanceof Number epochDay)) {
            return false;
        }
        LocalDate reportDate = LocalDate.ofEpochDay(epochDay.longValue());
        return !reportDate.isBefore(from) && !reportDate.isAfter(to)
                && scopes.stream().anyMatch(scope ->
                        scope.projectId().equals(project)
                                && !reportDate.isBefore(scope.startDate())
                                && !reportDate.isAfter(scope.endDate()));
    }

    private static String vectorId(String reportId) {
        return UUID.nameUUIDFromBytes(("handover-task:" + reportId).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
