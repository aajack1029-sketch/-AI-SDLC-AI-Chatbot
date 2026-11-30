package com.example.demo.onboarding;

import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Step 5c：新人第一次使用導引時，agent 自動提議到職日；導引回覆會說明提案狀態。 */
class OnboardingStartDateProposalTests {

    private static final String EMAIL = "new@example.com";

    private EmbeddedDatabase database;
    private OnboardingRepository onboarding;
    private StartDateProposalRepository proposals;
    private OnboardingFlowService service;
    private OnboardingFlowHandler handler;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        onboarding = new OnboardingRepository(database);
        proposals = new StartDateProposalRepository(database);
        service = new OnboardingFlowService(onboarding, new OnboardingStepCatalog());
        service.setProposals(proposals);
        MentorService mentors = new MentorService(mock(DailyReportSqlRepository.class),
                List.of(new MentorService.Module("前端", List.of("React"))), Map.of());
        handler = new OnboardingFlowHandler(service, mentors, mock(AuthorResolver.class),
                Clock.fixed(Instant.parse("2026-11-28T02:00:00Z"), ZoneOffset.UTC));
        handler.setProposals(proposals);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void firstVisitOnASaturdayProposesTheNextMondayButStartsCountingToday() {
        OnboardingFlowService.Status status = service.status(EMAIL, LocalDate.parse("2026-11-28"));

        assertThat(status.startDate()).isEqualTo(LocalDate.parse("2026-11-28"));
        StartDateProposalRepository.Proposal proposal = proposals.findByEmail(EMAIL).orElseThrow();
        assertThat(proposal.proposedDate()).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(proposal.status()).isEqualTo(StartDateProposalRepository.PENDING);
    }

    @Test
    void firstVisitOnAWeekdayProposesThatSameDayAndLaterVisitsAddNothing() {
        service.status(EMAIL, LocalDate.parse("2026-12-02"));
        service.status(EMAIL, LocalDate.parse("2026-12-03"));
        service.complete(EMAIL, 1, LocalDate.parse("2026-12-03"), LocalDate.parse("2026-12-03").atTime(10, 0));

        assertThat(proposals.countPending()).isEqualTo(1);
        assertThat(proposals.findByEmail(EMAIL).orElseThrow().proposedDate()).isEqualTo(LocalDate.parse("2026-12-02"));
    }

    @Test
    void accountsThatAlreadyHaveAStartDateGetNoProposal() {
        onboarding.createProfileIfAbsent("preset@example.com", LocalDate.parse("2026-11-16"), "陳大明");

        service.status("preset@example.com", LocalDate.parse("2026-11-30"));

        assertThat(proposals.findByEmail("preset@example.com")).isEmpty();
    }

    @Test
    void firstCompletionAlsoCreatesTheProposal() {
        service.complete(EMAIL, 1, LocalDate.parse("2026-12-02"), LocalDate.parse("2026-12-02").atTime(10, 0));

        assertThat(proposals.findByEmail(EMAIL)).isPresent();
    }

    @Test
    void withoutTheRepositoryEverythingStillWorks() {
        OnboardingFlowService plain = new OnboardingFlowService(onboarding, new OnboardingStepCatalog());

        assertThat(plain.status("plain@example.com", LocalDate.parse("2026-12-02")).dayNumber()).isEqualTo(1);
    }

    @Test
    void theProgressReplyExplainsWhetherTheStartDateIsStillWaitingForTheManager() {
        String pending = handler.handle("新人導引進度", EMAIL, "林小華").answer();
        assertThat(pending).contains("到職日尚待主管核准", "待核准的到職日");

        long id = proposals.findByEmail(EMAIL).orElseThrow().id();
        proposals.decide(id, StartDateProposalRepository.APPROVED, "mgr@example.com",
                LocalDate.parse("2026-11-30"), LocalDate.parse("2026-11-29").atStartOfDay());
        onboarding.updateStartDate(EMAIL, LocalDate.parse("2026-11-30"));
        assertThat(handler.handle("新人導引進度", EMAIL, "林小華").answer())
                .contains("到職日已由主管核准（2026-11-30）").doesNotContain("尚待主管核准");
    }

    @Test
    void aRejectedProposalIsExplainedToTheNewHire() {
        handler.handle("新人導引進度", EMAIL, "林小華");
        long id = proposals.findByEmail(EMAIL).orElseThrow().id();
        proposals.decide(id, StartDateProposalRepository.REJECTED, "mgr@example.com", null,
                LocalDate.parse("2026-11-29").atStartOfDay());

        assertThat(handler.handle("新人導引進度", EMAIL, "林小華").answer()).contains("主管駁回了到職日提議");
    }

    @Test
    void noNoteIsShownForAccountsWithoutAProposal() {
        onboarding.createProfileIfAbsent("preset@example.com", LocalDate.parse("2026-11-16"), "陳大明");

        assertThat(handler.handle("新人導引進度", "preset@example.com", "林小華").answer())
                .doesNotContain("到職日尚待", "到職日已由", "駁回");
    }
}
