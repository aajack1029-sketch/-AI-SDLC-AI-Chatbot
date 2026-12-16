package com.example.demo.itsupport;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ItTicketRulesTests {

    @Test
    void recognisesRequestsToOpenAnItTicket() {
        assertThat(ItTicketRules.isRequest("開 IT 工單：筆電無法連上公司 VPN")).isTrue();
        assertThat(ItTicketRules.isRequest("幫我開一張 IT 工單，申請 GitHub 權限")).isTrue();
        assertThat(ItTicketRules.isRequest("我要申請IT工單")).isTrue();
        assertThat(ItTicketRules.isRequest("建立資訊工單")).isTrue();
        assertThat(ItTicketRules.isRequest("我想找 IT 幫忙")).isTrue();
    }

    @Test
    void ignoresHandoverTicketsAndOtherQuestions() {
        assertThat(ItTicketRules.isRequest("幫我建立交接工單")).isFalse();
        assertThat(ItTicketRules.isRequest("開立交接 Issue")).isFalse();
        assertThat(ItTicketRules.isRequest("目前測試機的 IP 是多少？")).isFalse();
        assertThat(ItTicketRules.isRequest("公司帳號怎麼申請")).isFalse();
        assertThat(ItTicketRules.isRequest("新人導引進度")).isFalse();
        assertThat(ItTicketRules.isRequest(null)).isFalse();
    }

    @Test
    void reportAndProgressLookupsThatMentionTheTaskNameAreNotTicketRequests() {
        assertThat(ItTicketRules.isRequest("「建立 IT 支援工單自動分類流程」進度 65% 是哪一份日報？")).isFalse();
        assertThat(ItTicketRules.isRequest("張威廉的「建立 IT 支援工單自動分類流程」完成度是多少")).isFalse();
        assertThat(ItTicketRules.isRequest("哪份日報提到建立 IT 支援工單？")).isFalse();
        // 明確的開單指令不受影響，即使描述裡剛好有「進度」
        assertThat(ItTicketRules.isRequest("開 IT 工單：進度追蹤系統無法登入")).isTrue();
        assertThat(ItTicketRules.isRequest("幫我開一張 IT 工單，專案進度表打不開")).isTrue();
    }

    @Test
    void recognisesQuestionsAboutTheTicketProcess() {
        assertThat(ItTicketRules.isProcessQuestion("IT 工單草稿會立刻建立工單嗎？什麼時候才會正式建立？")).isTrue();
        assertThat(ItTicketRules.isProcessQuestion("IT 工單怎麼開")).isTrue();
        assertThat(ItTicketRules.isProcessQuestion("開 IT 工單：VPN 為什麼連不上？")).isFalse();
        assertThat(ItTicketRules.isProcessQuestion("幫我開 IT 工單可以嗎")).isFalse();
        assertThat(ItTicketRules.isProcessQuestion("幫我開一張 IT 工單，申請 GitHub 權限")).isFalse();
        assertThat(ItTicketRules.isProcessQuestion(null)).isFalse();
    }

    @Test
    void confirmationAndCancellationMustBeTheWholeMessage() {
        assertThat(ItTicketRules.isConfirmation("確認建立")).isTrue();
        assertThat(ItTicketRules.isConfirmation(" 確認。 ")).isTrue();
        assertThat(ItTicketRules.isConfirmation("好像可以，但我再想想")).isFalse();
        assertThat(ItTicketRules.isConfirmation("請確認建立前先告訴我內容")).isFalse();
        assertThat(ItTicketRules.isConfirmation("好")).isFalse();
        assertThat(ItTicketRules.isCancellation("取消")).isTrue();
        assertThat(ItTicketRules.isCancellation("算了！")).isTrue();
        assertThat(ItTicketRules.isCancellation("不要取消")).isFalse();
    }

    @Test
    void extractsTheDescriptionAfterTheColonAndCategorizes() {
        assertThat(ItTicketRules.extractDescription("開 IT 工單：筆電無法連上 VPN")).isEqualTo("筆電無法連上 VPN");
        assertThat(ItTicketRules.extractDescription("開 IT 工單: 螢幕壞了")).isEqualTo("螢幕壞了");
        assertThat(ItTicketRules.extractDescription("開 IT 工單")).isEqualTo("開 IT 工單");

        assertThat(ItTicketRules.categorize("無法登入公司帳號")).isEqualTo("帳號與權限");
        assertThat(ItTicketRules.categorize("筆電無法連上 VPN")).isEqualTo("網路與 VPN");
        assertThat(ItTicketRules.categorize("螢幕有壞點")).isEqualTo("設備");
        assertThat(ItTicketRules.categorize("需要安裝 IntelliJ 授權")).isEqualTo("軟體");
        assertThat(ItTicketRules.categorize("其他問題")).isEqualTo("其他");
    }
}
