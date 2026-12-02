package com.example.demo.itsupport;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TicketIssueSyncTests {

    private static final String URL = "https://api.github.com/repos/team/sim-tickets/issues";
    private static final ItTicketRepository.Ticket TICKET = new ItTicketRepository.Ticket(
            7, "dev_test@example.com", "網路與 VPN", "筆電無法連上公司 VPN", "OPEN",
            LocalDateTime.of(2026, 12, 2, 10, 0));

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private TicketIssueSync sync(boolean enabled, String token, String repo) {
        return new TicketIssueSync(builder, enabled, token, repo);
    }

    @Test
    void createsAnIssueWithTheTicketDetailsAndReturnsItsUrl() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer secret-token"))
                .andExpect(jsonPath("$.title").value("[IT-0007][網路與 VPN] 筆電無法連上公司 VPN"))
                .andExpect(jsonPath("$.labels[0]").value("it-ticket"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("dev_test@example.com")))
                .andRespond(withSuccess("{\"number\":12,\"html_url\":\"https://github.com/team/sim-tickets/issues/12\"}",
                        MediaType.APPLICATION_JSON));

        TicketIssueSync.Result result = sync(true, " secret-token ", "team/sim-tickets").sync(TICKET);

        assertThat(result.created()).isTrue();
        assertThat(result.url()).isEqualTo("https://github.com/team/sim-tickets/issues/12");
        server.verify();
    }

    @Test
    void doesNothingAndCallsNothingWhenDisabled() {
        assertThat(sync(false, "t", "team/sim-tickets").sync(TICKET)).isNull();
        server.verify();
    }

    @Test
    void reportsMissingConfigurationWithoutCallingGitHub() {
        assertThat(sync(true, "", "team/sim-tickets").sync(TICKET).failure()).contains("尚未設定完成");
        assertThat(sync(true, "t", "").sync(TICKET).failure()).contains("尚未設定完成");
        assertThat(sync(true, "t", "not-a-repo").sync(TICKET).created()).isFalse();
        server.verify();
    }

    @Test
    void mapsCommonGitHubErrorsToReadableReasons() {
        assertThat(failureFor(HttpStatus.UNAUTHORIZED)).contains("token", "401");
        assertThat(failureFor(HttpStatus.FORBIDDEN)).contains("Issues 寫入權限");
        assertThat(failureFor(HttpStatus.NOT_FOUND)).contains("找不到 repository");
        assertThat(failureFor(HttpStatus.GONE)).contains("沒有開啟 Issues");
        assertThat(failureFor(HttpStatus.UNPROCESSABLE_ENTITY)).contains("422");
        assertThat(failureFor(HttpStatus.BAD_GATEWAY)).contains("502");
    }

    private String failureFor(HttpStatus status) {
        RestClient.Builder own = RestClient.builder();
        MockRestServiceServer own1 = MockRestServiceServer.bindTo(own).build();
        own1.expect(requestTo(URL)).andRespond(withStatus(status));
        TicketIssueSync.Result result = new TicketIssueSync(own, true, "t", "team/sim-tickets").sync(TICKET);
        assertThat(result.created()).isFalse();
        return result.failure();
    }

    @Test
    void reportsAConnectionFailure() {
        server.expect(requestTo(URL)).andRespond(request -> { throw new IOException("boom"); });

        TicketIssueSync.Result result = sync(true, "t", "team/sim-tickets").sync(TICKET);

        assertThat(result.created()).isFalse();
        assertThat(result.failure()).contains("無法連線");
    }

    @Test
    void longSummariesAreShortenedInTheTitleButKeptInTheBody() {
        String longSummary = "很長的描述".repeat(40);
        ItTicketRepository.Ticket ticket = new ItTicketRepository.Ticket(
                8, "dev_test@example.com", "其他", longSummary, "OPEN", LocalDateTime.of(2026, 12, 2, 10, 0));

        assertThat(TicketIssueSync.titleOf(ticket)).hasSizeLessThan(110).endsWith("…");
        assertThat(TicketIssueSync.bodyOf(ticket)).contains(longSummary);
    }
}
