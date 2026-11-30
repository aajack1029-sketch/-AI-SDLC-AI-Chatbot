package com.example.demo.actions;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ActionShareRulesTests {

    @Test
    void recognisesRequestsToShareTheOperationLogWithTheManager() {
        assertThat(ActionShareRules.isShareRequest("把我的操作紀錄分享給主管")).isTrue();
        assertThat(ActionShareRules.isShareRequest("可以幫我把操作紀錄傳給主管看嗎")).isTrue();
        assertThat(ActionShareRules.isShareRequest("我想提供稽核紀錄給主管")).isTrue();
        assertThat(ActionShareRules.isShareRequest("給我看操作紀錄")).isFalse();
        assertThat(ActionShareRules.isShareRequest("把日報分享給主管")).isFalse();
        assertThat(ActionShareRules.isShareRequest("取消分享操作紀錄給主管")).isFalse();
        assertThat(ActionShareRules.isShareRequest(null)).isFalse();
    }

    @Test
    void recognisesRevokeRequestsOnlyWhenTheyMentionTheLogOrTheManager() {
        assertThat(ActionShareRules.isRevokeRequest("取消分享操作紀錄")).isTrue();
        assertThat(ActionShareRules.isRevokeRequest("停止分享給主管")).isTrue();
        assertThat(ActionShareRules.isRevokeRequest("取消分享")).isFalse();
        assertThat(ActionShareRules.isRevokeRequest("取消 IT 工單")).isFalse();
    }

    @Test
    void confirmationAndCancellationOfAPendingCard() {
        assertThat(ActionShareRules.isConfirmation("確認分享")).isTrue();
        assertThat(ActionShareRules.isConfirmation(" 確認分享。")).isTrue();
        assertThat(ActionShareRules.isConfirmation("確認建立")).isFalse();
        assertThat(ActionShareRules.isConfirmation("我確認分享給主管嗎")).isFalse();
        assertThat(ActionShareRules.isCancelOfPending("取消")).isTrue();
        assertThat(ActionShareRules.isCancelOfPending("取消分享")).isTrue();
        assertThat(ActionShareRules.isCancelOfPending("確認分享")).isFalse();
    }
}
