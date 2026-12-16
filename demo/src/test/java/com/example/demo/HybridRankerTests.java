package com.example.demo;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import static org.assertj.core.api.Assertions.assertThat;

class HybridRankerTests {

    private static Document doc(String id, String text) {
        return new Document(id, text, java.util.Map.of());
    }

    @Test
    void tokenizesLatinWordsAndChineseBigrams() {
        assertThat(HybridRanker.tokens("測試機 IP 是 192.168.1.105"))
                .contains("測試", "試機", "ip", "192.168.1.105");
    }

    @Test
    void keywordMatchPullsADocumentUpFromLowerInTheVectorOrder() {
        List<Document> vector = List.of(
                doc("a", "部署流程的一般說明與注意事項"),
                doc("b", "備份與還原的步驟說明"),
                doc("c", "測試機 IP 為 192.168.1.105，部署 SOP 在這裡"));

        List<Document> fused = HybridRanker.fuse("192.168.1.105 是哪一台", vector, 2);

        assertThat(fused).extracting(Document::getId).contains("c");
        assertThat(fused.get(0).getId()).isEqualTo("c");
    }

    @Test
    void keepsVectorOrderWhenNoKeywordMatches() {
        List<Document> vector = List.of(doc("a", "第一份"), doc("b", "第二份"), doc("c", "第三份"));

        List<Document> fused = HybridRanker.fuse("zzz", vector, 3);

        assertThat(fused).extracting(Document::getId).containsExactly("a", "b", "c");
    }

    @Test
    void truncatesToTheLimitAndNeverAddsDocuments() {
        List<Document> vector = List.of(
                doc("a", "alpha"), doc("b", "alpha beta"), doc("c", "gamma"), doc("d", "delta"));

        List<Document> fused = HybridRanker.fuse("alpha", vector, 2);

        assertThat(fused).hasSize(2);
        assertThat(vector).containsAll(fused);
    }

    @Test
    void handlesEmptyInputs() {
        assertThat(HybridRanker.fuse("x", null, 3)).isEmpty();
        assertThat(HybridRanker.fuse("x", List.of(), 3)).isEmpty();
        assertThat(HybridRanker.fuse("x", List.of(doc("a", "x")), 0)).isEmpty();
        assertThat(HybridRanker.fuse(null, List.of(doc("a", "x"), doc("b", "y")), 2))
                .extracting(Document::getId).containsExactly("a", "b");
    }
}
