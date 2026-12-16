package com.example.demo.monitoring;

import com.example.demo.ChatStatus;
import com.example.demo.RequestMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MonitoringServiceTests {

    @AfterEach
    void tearDown() {
        RequestMetrics.clear();
    }

    private static RequestMetrics.Snapshot snapshotWith(int geminiAnswers, long retrievalMs) {
        RequestMetrics.begin();
        for (int i = 0; i < geminiAnswers; i++) {
            RequestMetrics.count("gemini.answer");
        }
        RequestMetrics.time("retrieval", () -> {
            try {
                Thread.sleep(retrievalMs);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        RequestMetrics.Snapshot snapshot = RequestMetrics.snapshot();
        RequestMetrics.clear();
        return snapshot;
    }

    @Test
    void emptySummaryHasZerosAndNoDivisionErrors() {
        MonitoringService.Summary summary = new MonitoringService(10).summary();

        assertThat(summary.windowSize()).isZero();
        assertThat(summary.totalRecorded()).isZero();
        assertThat(summary.errorRate()).isZero();
        assertThat(summary.latency().p95()).isZero();
        assertThat(summary.byIntent()).isEmpty();
        assertThat(summary.recent()).isEmpty();
    }

    @Test
    void calculatesNearestRankPercentilesAndStatusCounts() {
        MonitoringService service = new MonitoringService(100);
        for (int ms = 1; ms <= 10; ms++) {
            service.record("DAILY_STATUS", ms == 10 ? ChatStatus.ERROR : ChatStatus.SUCCESS, ms * 100L, null);
        }

        MonitoringService.Summary summary = service.summary();

        assertThat(summary.windowSize()).isEqualTo(10);
        assertThat(summary.latency().p50()).isEqualTo(500);
        assertThat(summary.latency().p95()).isEqualTo(1000);
        assertThat(summary.latency().max()).isEqualTo(1000);
        assertThat(summary.latency().mean()).isEqualTo(550.0);
        assertThat(summary.byStatus()).containsEntry("SUCCESS", 9).containsEntry("ERROR", 1);
        assertThat(summary.errorRate()).isEqualTo(0.1);
    }

    @Test
    void keepsOnlyTheLatestSamplesButCountsEverything() {
        MonitoringService service = new MonitoringService(3);
        for (int i = 1; i <= 5; i++) {
            service.record("GENERAL_CHAT", ChatStatus.SUCCESS, i * 10L, null);
        }

        MonitoringService.Summary summary = service.summary();

        assertThat(summary.windowSize()).isEqualTo(3);
        assertThat(summary.totalRecorded()).isEqualTo(5);
        assertThat(summary.capacity()).isEqualTo(3);
        assertThat(summary.recent()).extracting(MonitoringService.Point::serverMs)
                .containsExactly(30L, 40L, 50L);
    }

    @Test
    void groupsByIntentAndAveragesGeminiCallsAndStages() {
        MonitoringService service = new MonitoringService(10);
        service.record("DAILY_STATUS", ChatStatus.SUCCESS, 2000, snapshotWith(2, 30));
        service.record("DAILY_STATUS", ChatStatus.SUCCESS, 4000, snapshotWith(4, 30));
        service.record("ALERT_LIST", ChatStatus.SUCCESS, 10, snapshotWith(0, 0));

        MonitoringService.Summary summary = service.summary();

        assertThat(summary.byIntent()).extracting(MonitoringService.IntentStat::intent)
                .containsExactly("DAILY_STATUS", "ALERT_LIST");
        MonitoringService.IntentStat daily = summary.byIntent().get(0);
        assertThat(daily.count()).isEqualTo(2);
        assertThat(daily.geminiCallsMean()).isEqualTo(3.0);
        assertThat(summary.geminiCallsMean()).isEqualTo(2.0);
        assertThat(summary.stagesMeanMs()).containsKey("retrieval");
        assertThat(summary.stagesMeanMs().get("retrieval")).isGreaterThan(0.0);
    }

    @Test
    void usesUnknownForMissingIntentAndKeepsNoRequestContent() {
        MonitoringService service = new MonitoringService(10);
        service.record(null, null, -5, null);

        MonitoringService.Summary summary = service.summary();

        assertThat(summary.byIntent()).extracting(MonitoringService.IntentStat::intent).containsExactly("UNKNOWN");
        assertThat(summary.byStatus()).containsEntry("ERROR", 1);
        assertThat(summary.latency().max()).isZero();
        assertThat(MonitoringService.Sample.class.getRecordComponents())
                .extracting(component -> component.getName())
                .doesNotContain("message", "answer", "userId", "query");
    }

    @Test
    void percentileHandlesSmallLists() {
        assertThat(MonitoringService.percentile(List.of(), 95)).isZero();
        assertThat(MonitoringService.percentile(List.of(7L), 50)).isEqualTo(7);
        assertThat(MonitoringService.percentile(List.of(1L, 2L), 95)).isEqualTo(2);
    }
}
