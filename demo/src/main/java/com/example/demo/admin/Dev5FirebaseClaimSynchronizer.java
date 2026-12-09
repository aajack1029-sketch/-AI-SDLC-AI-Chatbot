package com.example.demo.admin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Keep the local/test Firebase account aligned with the least-privilege developer role. */
@Component
@Profile({"local", "test"})
@ConditionalOnProperty(name = "app.admin.enabled", havingValue = "true")
class Dev5FirebaseClaimSynchronizer implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(Dev5FirebaseClaimSynchronizer.class);
    private static final String EMAIL = "dev5_test@example.com";

    private final AdminUserService adminUserService;

    Dev5FirebaseClaimSynchronizer(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        AdminUser synced = adminUserService.ensureRole(EMAIL, "DEVELOPER");
        LOG.info("Firebase custom role verified for {}: {}", synced.email(), String.join(",", synced.roles()));
    }
}
