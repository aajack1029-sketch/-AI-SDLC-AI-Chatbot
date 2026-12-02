package com.example.demo.itsupport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;

/**
 * 工單確認建立後，選擇性地在 GitHub 開一張對應的 Issue (Step 5e)。
 * <ul>
 *   <li>預設關閉 (環境變數 {@code IT_TICKET_GITHUB_ENABLED}，預設 false)；token 與 repo 只從環境變數 IT_TICKET_GITHUB_TOKEN／IT_TICKET_GITHUB_REPO 取得，不進 Git。</li>
 *   <li>單向：工單 → Issue。GitHub 失敗不影響工單本身，只回報「同步失敗」讓使用者知道。</li>
 *   <li>Issue 只放工單編號、分類、問題描述、申請人，不放其他資料。</li>
 *   <li>專題展示與測試階段允許連外網；正式上線改接地端 GitLab／Jira 的做法見 docs/deployment。</li>
 * </ul>
 */
@Component
public class TicketIssueSync {

    private static final Logger LOG = LoggerFactory.getLogger(TicketIssueSync.class);
    private static final String GITHUB_API_URL = "https://api.github.com";
    private static final int MAX_TITLE_SUMMARY = 80;

    /** 同步結果：成功時有編號與網址，失敗時有給使用者看的原因。 */
    public record Result(boolean created, String url, String failure) {
        static Result ok(String url) {
            return new Result(true, url, null);
        }

        static Result failed(String reason) {
            return new Result(false, null, reason);
        }
    }

    private record Created(int number, String html_url) { }

    private final RestClient restClient;
    private final boolean enabled;
    private final String token;
    private final String owner;
    private final String repository;

    @Autowired
    public TicketIssueSync(
            RestClient.Builder restClientBuilder,
            @Value("${IT_TICKET_GITHUB_ENABLED:${app.it-tickets.github.enabled:false}}") boolean enabled,
            @Value("${IT_TICKET_GITHUB_TOKEN:${app.it-tickets.github.token:}}") String token,
            @Value("${IT_TICKET_GITHUB_REPO:${app.it-tickets.github.repo:}}") String repo) {
        this.restClient = restClientBuilder.clone().baseUrl(GITHUB_API_URL).build();
        this.enabled = enabled;
        this.token = token == null ? "" : token.trim();
        String[] parts = repo == null ? new String[0] : repo.trim().split("/", -1);
        boolean valid = parts.length == 2 && StringUtils.hasText(parts[0]) && StringUtils.hasText(parts[1]);
        this.owner = valid ? parts[0].trim() : "";
        this.repository = valid ? parts[1].trim() : "";
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 為工單開 Issue；功能關閉時回傳 null (呼叫端什麼都不用顯示)。 */
    public Result sync(ItTicketRepository.Ticket ticket) {
        if (!enabled) {
            return null;
        }
        if (!StringUtils.hasText(token) || !StringUtils.hasText(owner)) {
            LOG.warn("IT 工單同步已開啟，但缺少 token 或 repo（IT_TICKET_GITHUB_TOKEN／IT_TICKET_GITHUB_REPO）");
            return Result.failed("GitHub 同步尚未設定完成（缺少 token 或 repository）");
        }
        Map<String, Object> body = Map.of(
                "title", titleOf(ticket),
                "body", bodyOf(ticket),
                "labels", List.of("it-ticket"));
        try {
            Created created = restClient.post()
                    .uri("/repos/{owner}/{repo}/issues", owner, repository)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("Authorization", "Bearer " + token)
                    .body(body)
                    .retrieve()
                    .body(Created.class);
            if (created == null || created.number() < 1) {
                return Result.failed("GitHub 回應格式不正確");
            }
            String url = StringUtils.hasText(created.html_url()) ? created.html_url()
                    : "https://github.com/%s/%s/issues/%d".formatted(owner, repository, created.number());
            LOG.info("工單 {} 已同步為 GitHub Issue #{}", ticket.code(), created.number());
            return Result.ok(url);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            LOG.warn("工單 {} 同步 GitHub 失敗：HTTP {}", ticket.code(), status);
            return Result.failed(switch (status) {
                case 401 -> "GitHub 不接受目前的 token（HTTP 401）";
                case 403 -> "GitHub 拒絕建立 Issue（HTTP 403），請確認 token 有 Issues 寫入權限";
                case 404 -> "找不到 repository 或 token 沒有權限（HTTP 404）";
                case 410 -> "這個 repository 沒有開啟 Issues（HTTP 410）";
                case 422 -> "GitHub 拒絕這筆資料（HTTP 422）";
                default -> "GitHub 回應錯誤（HTTP " + status + "）";
            });
        } catch (RestClientException exception) {
            LOG.warn("工單 {} 同步 GitHub 失敗：{}", ticket.code(), exception.getClass().getSimpleName());
            return Result.failed("無法連線到 GitHub");
        }
    }

    static String titleOf(ItTicketRepository.Ticket ticket) {
        String summary = ticket.summary().replaceAll("\\s+", " ").trim();
        if (summary.length() > MAX_TITLE_SUMMARY) {
            summary = summary.substring(0, MAX_TITLE_SUMMARY) + "…";
        }
        return "[%s][%s] %s".formatted(ticket.code(), ticket.category(), summary);
    }

    static String bodyOf(ItTicketRepository.Ticket ticket) {
        return """
                ## IT 工單 %s
                - 分類：%s
                - 申請人：%s
                - 建立時間：%s

                ## 問題描述
                %s

                _由 SDLC AI Chatbot 在使用者確認後自動建立。_
                """.formatted(ticket.code(), ticket.category(), ticket.requesterEmail(),
                ticket.createdAt(), ticket.summary());
    }
}
