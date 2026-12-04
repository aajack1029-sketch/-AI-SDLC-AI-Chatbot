package com.example.demo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequestMetricsTests {

    @AfterEach
    void tearDown() {
        RequestMetrics.clear();
    }

    @Test
    void doesNothingAndStillRunsTheActionWhenNoRequestIsBeingMeasured() {
        RequestMetrics.count("gemini.answer");

        assertThat(RequestMetrics.time("retrieval", () -> "result")).isEqualTo("result");
        assertThat(RequestMetrics.snapshot()).isNull();
    }

    @Test
    void countsCallsAndAccumulatesStageTimes() {
        RequestMetrics.begin();
        RequestMetrics.count("gemini.intent");
        RequestMetrics.count("vector.search");
        RequestMetrics.count("vector.search");
        RequestMetrics.count("gemini.answer");
        RequestMetrics.time("retrieval", () -> sleep(20));
        RequestMetrics.time("retrieval", () -> sleep(20));

        RequestMetrics.Snapshot snapshot = RequestMetrics.snapshot();

        assertThat(snapshot.counts()).containsEntry("gemini.intent", 1)
                .containsEntry("vector.search", 2).containsEntry("gemini.answer", 1);
        assertThat(snapshot.geminiCalls()).isEqualTo(4);
        assertThat(snapshot.stagesMs().get("retrieval")).isGreaterThanOrEqualTo(35L);
        assertThat(snapshot.serverMs()).isGreaterThanOrEqualTo(35L);
    }

    @Test
    void onlyModelCallsAndVectorSearchesCountAsGeminiCalls() {
        RequestMetrics.begin();
        RequestMetrics.count("something.else");

        assertThat(RequestMetrics.snapshot().geminiCalls()).isZero();
    }

    @Test
    void timeStillRecordsTheStageWhenTheActionThrows() {
        RequestMetrics.begin();

        try {
            RequestMetrics.time("rerank", () -> {
                throw new IllegalStateException("boom");
            });
        } catch (IllegalStateException expected) {
            // 預期的例外
        }

        assertThat(RequestMetrics.snapshot().stagesMs()).containsKey("rerank");
    }

    @Test
    void addAccumulatesNumbersAndIgnoresNulls() {
        RequestMetrics.begin();

        RequestMetrics.add("tokens.total", 100);
        RequestMetrics.add("tokens.total", 50);
        RequestMetrics.add("tokens.total", null);

        assertThat(RequestMetrics.snapshot().counts()).containsEntry("tokens.total", 150);
        RequestMetrics.clear();
        RequestMetrics.add("tokens.total", 1);
        assertThat(RequestMetrics.snapshot()).isNull();
    }

    @Test
    void clearForgetsTheCurrentRequest() {
        RequestMetrics.begin();
        RequestMetrics.clear();

        assertThat(RequestMetrics.snapshot()).isNull();
    }

    private static Object sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        return null;
    }
}
