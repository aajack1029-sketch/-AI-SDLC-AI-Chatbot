package com.example.demo.admin;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FirebaseAdminGatewayTests {

    private final FirebaseAdminGateway disabled = new FirebaseAdminGateway(false, "demo-project");

    @Test
    void everyOperationReportsUnavailableWhenTheFeatureIsOff() {
        assertThatThrownBy(disabled::listUsers).isInstanceOfSatisfying(AdminException.class, this::unavailable);
        assertThatThrownBy(() -> disabled.findByEmail("a@example.com"))
                .isInstanceOfSatisfying(AdminException.class, this::unavailable);
        assertThatThrownBy(() -> disabled.createUser("a@example.com", "S3cretPass!", "DEVELOPER"))
                .isInstanceOfSatisfying(AdminException.class, this::unavailable);
        assertThatThrownBy(() -> disabled.setRole("a@example.com", "MANAGER"))
                .isInstanceOfSatisfying(AdminException.class, this::unavailable);
    }

    private void unavailable(AdminException exception) {
        assertThat(exception.kind()).isEqualTo(AdminException.Kind.UNAVAILABLE);
        assertThat(exception.getMessage()).contains("APP_ADMIN_ENABLED=true");
    }

    @Test
    void failureTextShowsTheErrorCodeTheMessageAndAHint() {
        String text = FirebaseAdminGateway.describeFailure("UNKNOWN",
                "Error while calling Identity Toolkit: 403 PERMISSION_DENIED", null);

        assertThat(text).contains("錯誤代碼 UNKNOWN", "403 PERMISSION_DENIED", "Firebase Authentication Admin");
    }

    @Test
    void hintsCoverTheCommonSetupProblems() {
        assertThat(FirebaseAdminGateway.hintFor("identity toolkit api has not been used in project 123"))
                .contains("services enable");
        assertThat(FirebaseAdminGateway.hintFor("user_project_denied: caller does not have quota"))
                .contains("set-quota-project");
        assertThat(FirebaseAdminGateway.hintFor("invalid_grant: token has been expired or revoked"))
                .contains("application-default login");
        assertThat(FirebaseAdminGateway.hintFor("the caller does not have permission")).contains("Authentication");
        assertThat(FirebaseAdminGateway.hintFor("something unexpected")).contains("後端日誌");
        assertThat(FirebaseAdminGateway.hintFor(null)).contains("後端日誌");
    }

    @Test
    void aRootCauseIsUsedWhenTheMessageIsEmpty() {
        String text = FirebaseAdminGateway.describeFailure(null, " ", "IOException: connection reset");

        assertThat(text).contains("IOException: connection reset").doesNotContain("錯誤代碼");
    }

    @Test
    void veryLongMessagesAreTruncated() {
        String text = FirebaseAdminGateway.describeFailure("X", "e".repeat(500), null);

        assertThat(text).contains("…").hasSizeLessThan(500);
    }
}
