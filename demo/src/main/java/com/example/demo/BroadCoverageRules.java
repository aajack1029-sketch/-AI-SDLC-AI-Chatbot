package com.example.demo;

import java.util.regex.Pattern;

/**
 * 判斷問題是不是在要「全部／所有人」的資料 (Step 5h-5)。
 *
 * <p>這類問題 (例如「整理 10/05 當天所有同仁的日報」) 的答案本來就需要很多份日報，
 * 不能像一般問題一樣重排序後只留 3 份，否則會漏人。判斷到時會多取一些候選並全部交給回答。
 */
final class BroadCoverageRules {

    static final int BROAD_TOP_K = 12;

    private static final Pattern BROAD = Pattern.compile(
            "所有|全部|全體|全員|全組|每位|每一位|每個人|大家|各位|整個團隊|整個部門|整個小組|小組成員"
                    + "|團隊成員|團隊的");

    private BroadCoverageRules() {
    }

    static boolean isBroadQuery(String query) {
        return query != null && BROAD.matcher(query).find();
    }
}
