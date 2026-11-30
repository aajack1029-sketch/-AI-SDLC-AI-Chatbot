package com.example.demo.analytics;

import com.example.demo.report.TaskPriority;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MetricWeightsTests {

    @Test
    void defaultsAreTheProposedCoefficients() {
        MetricWeights weights = MetricWeights.DEFAULT;

        assertThat(weights.weightOf(TaskPriority.HIGH, false)).isEqualTo(1.5);
        assertThat(weights.weightOf(TaskPriority.MEDIUM, false)).isEqualTo(1.0);
        assertThat(weights.weightOf(TaskPriority.LOW, false)).isEqualTo(0.7);
    }

    @Test
    void anOpenBlockedTaskGetsTheExtraFactorOnTopOfItsPriority() {
        MetricWeights weights = MetricWeights.DEFAULT;

        assertThat(weights.weightOf(TaskPriority.HIGH, true)).isCloseTo(1.8, within(1e-9));
        assertThat(weights.weightOf(TaskPriority.MEDIUM, true)).isCloseTo(1.2, within(1e-9));
        assertThat(weights.weightOf(TaskPriority.LOW, true)).isCloseTo(0.84, within(1e-9));
    }

    @Test
    void aMissingPriorityCountsAsMedium() {
        assertThat(MetricWeights.DEFAULT.weightOf(null, false)).isEqualTo(1.0);
    }

    @Test
    void valuesOutsideTheSaneRangeAreClamped() {
        MetricWeights weights = new MetricWeights(100, 0, -1, Double.NaN);

        assertThat(weights.high()).isEqualTo(5.0);
        assertThat(weights.medium()).isEqualTo(0.1);
        assertThat(weights.low()).isEqualTo(0.1);
        assertThat(weights.blockedFactor()).isEqualTo(1.0);
    }
}
