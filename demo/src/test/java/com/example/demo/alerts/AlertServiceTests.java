package com.example.demo.alerts;

import com.example.demo.alerts.AlertRepository.Alert;
import com.example.demo.analytics.StagnationService;
import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.StructuredReport;
import com.example.demo.report.StructuredTask;
import com.example.demo.report.SupplementReportLoader;
import com.example.demo.report.TaskPriority;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.UserAuthorLoader;
import com.example.demo.report.UserAuthorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlertServiceTests {

    private EmbeddedDatabase database;
    private DailyReportSqlRepository reports;
    private AlertRepository alerts;
    private AlertService service;

    @BeforeEach
    void setUp() throws Exception {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        reports = new DailyReportSqlRepository(database);
        new SupplementReportLoader(reports, true, "/Data/legacy_supplement_fixture.json").run();
        alerts = new AlertRepository(database);
        service = new AlertService(new StagnationService(reports), alerts,
                Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneId.of("Asia/Taipei")));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void firstRunCreatesOneAlertPerStagnantTaskAndASecondRunDoesNotDuplicate() {
        AlertService.RunResult first = service.runCheck();
        AlertService.RunResult second = service.runCheck();

        assertThat(first.asOf()).isEqualTo(LocalDate.parse("2026-11-27"));
        assertThat(first.created()).isEqualTo(4);
        assertThat(first.open()).isEqualTo(4);
        assertThat(second.created()).isZero();
        assertThat(second.resolved()).isZero();
        assertThat(second.open()).isEqualTo(4);
        assertThat(alerts.list(null, false)).hasSize(4)
                .allSatisfy(alert -> assertThat(alert.status()).isEqualTo(AlertRepository.OPEN));
        assertThat(alerts.list("陳大明", false)).singleElement().satisfies(alert ->
                assertThat(alert.message()).contains("【停滯提醒】陳大明｜整合 SSO 登入流程", "30% → 35%", "連續卡關"));
    }

    @Test
    void acknowledgedAlertsStayAcknowledgedOnLaterRuns() {
        service.runCheck();
        Alert chen = alerts.list("陳大明", false).get(0);

        service.acknowledge(chen.id(), "DEVELOPER", "陳大明");
        service.runCheck();

        assertThat(alerts.findById(chen.id()).orElseThrow().status()).isEqualTo(AlertRepository.ACKNOWLEDGED);
    }

    @Test
    void alertsAreResolvedWhenTheTaskIsNoLongerStagnant() {
        service.runCheck();
        // 陳大明後來把 SSO 做到 80% 且不再卡關
        reports.save(new StructuredReport("REP-SIM-LATER", LocalDate.parse("2026-11-30"), "陳大明",
                "高級前端工程師", "X專案（模擬補充資料）", "DEVELOPER",
                List.of(new StructuredTask("整合 SSO 登入流程到前端管理介面", 80, TaskPriority.HIGH, false, null))));

        AlertService.RunResult result = service.runCheck();

        assertThat(result.resolved()).isEqualTo(1);
        assertThat(alerts.list("陳大明", false)).isEmpty();
        assertThat(alerts.list("陳大明", true)).singleElement()
                .satisfies(alert -> assertThat(alert.status()).isEqualTo(AlertRepository.RESOLVED));
    }

    @Test
    void aTaskThatBecomesStagnantAgainAfterBeingResolvedGetsANewAlert() {
        service.runCheck();
        Alert old = alerts.list("林小華", false).get(0);
        alerts.setStatus(old.id(), AlertRepository.RESOLVED, java.time.LocalDateTime.parse("2026-11-29T10:00:00"));

        assertThat(service.runCheck().created()).isEqualTo(1);
        assertThat(alerts.list("林小華", false)).hasSize(1);
        assertThat(alerts.list("林小華", true)).hasSize(2);
    }

    @Test
    void employeesSeeAndAcknowledgeOnlyTheirOwnAlerts() {
        service.runCheck();
        Alert chen = alerts.list("陳大明", false).get(0);

        assertThat(service.list("DEVELOPER", "林小華", null, false)).extracting(Alert::author).containsOnly("林小華");
        assertThat(service.list("MANAGER", null, null, false)).hasSize(4);
        assertThat(service.list("MANAGER", null, "陳大明", false)).hasSize(1);
        assertThatThrownBy(() -> service.list("DEVELOPER", "林小華", "陳大明", false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.list("DEVELOPER", null, null, false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.list("GUEST", "林小華", null, false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.acknowledge(chen.id(), "DEVELOPER", "林小華"))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(service.acknowledge(chen.id(), "MANAGER", null).status())
                .isEqualTo(AlertRepository.ACKNOWLEDGED);
        assertThatThrownBy(() -> service.acknowledge(9999, "MANAGER", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dev5UidResolvesToHuangAndAlertApiReturnsOnlyHerRows() throws Exception {
        LocalDate today = LocalDate.now();
        alerts.create("黃雅婷", "自己的 onboarding 任務", "自己的提醒", 8, today, java.time.LocalDateTime.now());
        alerts.create("林小華", "其他人的後端任務", "其他人的提醒", 12, today, java.time.LocalDateTime.now());
        UserAuthorRepository userAuthors = new UserAuthorRepository(database);
        new UserAuthorLoader(userAuthors).run();
        AuthorResolver resolver = new AuthorResolver(userAuthors);
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject("7OHgzQZz3bRqND8hGXuSvSL1Kap1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim("email", "dev5_test@example.com")
                .build();
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(
                jwt, List.of(new SimpleGrantedAuthority("ROLE_DEVELOPER")));

        assertThat(userAuthors.findAuthorByUid(jwt.getSubject())).contains("黃雅婷");
        assertThat(resolver.resolve(authentication)).contains("黃雅婷");
        assertThat(authentication.getAuthorities())
                .extracting(authority -> authority.getAuthority())
                .containsExactly("ROLE_DEVELOPER");

        Object body = new AlertController(service, resolver).list(null, "all", authentication).getBody();
        assertThat((List<?>) body).extracting(alert -> ((Alert) alert).author())
                .containsOnly("黃雅婷");
    }

    @Test
    void doesNotResolveAnythingWhenThereIsNoReportData() {
        long id = alerts.create("甲", "某任務", "訊息", 10, LocalDate.parse("2026-11-01"),
                java.time.LocalDateTime.parse("2026-11-01T09:00:00"));
        AlertService emptyService = new AlertService(
                new StagnationService(new DailyReportSqlRepository(
                        new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).setName("empty4c")
                                .addScript("classpath:schema.sql").build())),
                alerts, Clock.systemDefaultZone());

        AlertService.RunResult result = emptyService.runCheck();

        assertThat(result.asOf()).isNull();
        assertThat(result.resolved()).isZero();
        assertThat(alerts.findById(id).orElseThrow().status()).isEqualTo(AlertRepository.OPEN);
    }
}
