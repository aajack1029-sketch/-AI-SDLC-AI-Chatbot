package com.example.demo.onboarding;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 新人導引、公司政策、日報撰寫方式這類固定句型的關鍵字規則。
 * 與交接摘要一樣，先用規則判斷，沒命中才交給 LLM 分類 (Gemini 的意圖判斷不夠穩定)。
 * 規則刻意保守：只收「怎麼做、有什麼規定」這類明確的操作或制度問題，
 * 不會攔截「某人日報寫了什麼」或「目前測試機 IP」這類查詢。
 */
public final class OnboardingIntentRules {

    private static final Pattern ONBOARDING = Pattern.compile(
            // 日報該怎麼寫 / 範例
            "日報.{0,8}(怎麼寫|如何寫|怎麼填|如何填|怎樣寫|範例|範本|格式|寫什麼|要寫什麼|撰寫)"
                    + "|(怎麼|如何|怎樣).{0,4}(寫|填|撰寫).{0,6}日報"
                    // 新人身分與入職流程
                    + "|新人|新進|入職|到職第|報到|第一天|第一週|onboarding"
                    // 公司制度
                    + "|特休|年假|請假(規定|制度|流程)|怎麼請假|如何請假|福利|報帳|差旅|員工手冊"
                    + "|請假代理.{0,8}(怎麼|如何|流程|設定|申請|規定)"
                    + "|(怎麼|如何|流程|設定|申請).{0,8}請假代理"
                    + "|公司(政策|制度|規定)|上下班|彈性工時|工時制度"
                    // 環境與流程教學
                    + "|(開發)?環境(建置|安裝).{0,10}(步驟|教學|怎麼|如何|流程)"
                    + "|(怎麼|如何|怎樣).{0,6}(建置|安裝|設定).{0,6}(開發環境|jdk|node|docker|git)"
                    + "|本機.{0,6}(怎麼|如何).{0,4}(跑起來|啟動|執行)"
                    + "|(pull request|\\bpr\\b|分支).{0,6}(流程|規範|怎麼開|如何開)"
                    // Mentor 與技術模組聯絡窗口
                    + "|模組.{0,8}(負責人|窗口)|(?:模組)?負責人.{0,6}(是誰|有哪些)"
                    + "|誰負責|找誰問|mentor|導師|窗口"
                    // 學習路線
                    + "|(30|三十).{0,2}天.{0,6}(計畫|路線|目標)|學習路線");

    private OnboardingIntentRules() {
    }

    public static boolean isOnboardingRequest(String userQuery) {
        if (userQuery == null || userQuery.isBlank()) {
            return false;
        }
        return ONBOARDING.matcher(userQuery.toLowerCase(Locale.ROOT)).find();
    }
}
