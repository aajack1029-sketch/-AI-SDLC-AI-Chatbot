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
}
