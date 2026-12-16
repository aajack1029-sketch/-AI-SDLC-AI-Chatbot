package com.example.demo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.ai.document.Document;

/**
 * 混合檢索 (審查待辦 13)：把「向量相似度排名」和「關鍵字 (BM25) 排名」用 RRF 合併。
 *
 * <p>純向量檢索對專有名詞、IP、編號這類「字面一定要出現」的問題比較弱；關鍵字排名可以把它們補回來。
 * 這裡的關鍵字排名只在向量檢索取回的候選池內計算 (不另建全文索引)，所以它是「擴大候選池後重排」，
 * 不是獨立的第二條檢索管道：沒進候選池的文件，關鍵字再吻合也撈不到。這是刻意的取捨 (不用改 Qdrant 設定)。
 *
 * <p>只處理排序與截斷，不改任何權限過濾 (過濾條件在向量檢索階段就已套用)。
 */
final class HybridRanker {

    /** RRF 常數；60 是文獻常用值。 */
    static final int RRF_K = 60;
    private static final double BM25_K1 = 1.2;
    private static final double BM25_B = 0.75;
    private static final Pattern LATIN = Pattern.compile("[a-z0-9][a-z0-9_.\\-]*[a-z0-9]|[a-z0-9]");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]+");

    private HybridRanker() {
    }

    /**
     * @param vectorRanked 依向量相似度由高到低排好的候選 (候選池)
     * @param limit        最後保留幾份
     */
    static List<Document> fuse(String query, List<Document> vectorRanked, int limit) {
        if (vectorRanked == null || vectorRanked.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<Document> candidates = vectorRanked.stream().filter(Objects::nonNull).toList();
        if (candidates.size() <= 1) {
            return candidates;
        }
        Set<String> queryTerms = tokens(query);
        double[] bm25 = bm25Scores(queryTerms, candidates);

        List<Integer> lexicalOrder = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            if (bm25[i] > 0) {
                lexicalOrder.add(i);
            }
        }
        lexicalOrder.sort(Comparator.<Integer>comparingDouble(i -> -bm25[i]).thenComparingInt(i -> i));
        Map<Integer, Integer> lexicalRank = new HashMap<>();
        for (int rank = 0; rank < lexicalOrder.size(); rank++) {
            lexicalRank.put(lexicalOrder.get(rank), rank);
        }

        double[] fused = new double[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            fused[i] = 1.0 / (RRF_K + i + 1);
            Integer lexical = lexicalRank.get(i);
            if (lexical != null) {
                fused[i] += 1.0 / (RRF_K + lexical + 1);
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.<Integer>comparingDouble(i -> -fused[i]).thenComparingInt(i -> i));
        return order.stream().limit(limit).map(candidates::get).toList();
    }

    private static double[] bm25Scores(Set<String> queryTerms, List<Document> candidates) {
        int n = candidates.size();
        List<Set<String>> docTerms = new ArrayList<>();
        List<Map<String, Integer>> docFreq = new ArrayList<>();
        double totalLength = 0;
        for (Document document : candidates) {
            List<String> all = tokenList(document.getText());
            Map<String, Integer> tf = new HashMap<>();
            all.forEach(term -> tf.merge(term, 1, Integer::sum));
            docFreq.add(tf);
            docTerms.add(new HashSet<>(all));
            totalLength += all.size();
        }
        double averageLength = Math.max(1.0, totalLength / n);
        double[] scores = new double[n];
        for (String term : queryTerms) {
            int documentsWithTerm = 0;
            for (Set<String> terms : docTerms) {
                if (terms.contains(term)) {
                    documentsWithTerm++;
                }
            }
            if (documentsWithTerm == 0) {
                continue;
            }
            double idf = Math.log(1 + (n - documentsWithTerm + 0.5) / (documentsWithTerm + 0.5));
            for (int i = 0; i < n; i++) {
                int tf = docFreq.get(i).getOrDefault(term, 0);
                if (tf == 0) {
                    continue;
                }
                double length = docFreq.get(i).values().stream().mapToInt(v -> v).sum();
                double norm = tf + BM25_K1 * (1 - BM25_B + BM25_B * length / averageLength);
                scores[i] += idf * tf * (BM25_K1 + 1) / norm;
            }
        }
        return scores;
    }

    static Set<String> tokens(String text) {
        return new HashSet<>(tokenList(text));
    }

    /** 英數字詞 (小寫、至少 1 字元，保留 IP、版本號這類帶點的字串)；中文用相鄰兩字 (bigram)。 */
    static List<String> tokenList(String text) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher latin = LATIN.matcher(lower);
        while (latin.find()) {
            result.add(latin.group());
        }
        Matcher cjk = CJK_RUN.matcher(lower);
        while (cjk.find()) {
            String run = cjk.group();
            if (run.length() == 1) {
                result.add(run);
                continue;
            }
            for (int i = 0; i + 1 < run.length(); i++) {
                result.add(run.substring(i, i + 2));
            }
        }
        return result;
    }
}
