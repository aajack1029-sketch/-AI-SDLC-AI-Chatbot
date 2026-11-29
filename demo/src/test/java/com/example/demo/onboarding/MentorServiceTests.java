package com.example.demo.onboarding;

import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.DailyReportSqlRepository.AuthorTaskCount;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MentorServiceTests {

    private static final List<MentorService.Module> MODULES = List.of(
            new MentorService.Module("前端", List.of("React", "打包")),
            new MentorService.Module("雲端 / DevOps", List.of("Docker", "部署")));

    private static MentorService service(DailyReportSqlRepository repository) {
        return new MentorService(repository, MODULES, Map.of("陳大明", "chen@example.com"));
    }

    @Test
    void bundledModuleAndContactFilesLoad() {
        MentorService service = new MentorService(mock(DailyReportSqlRepository.class));

        assertThat(service.detectModules("前端打包的問題該問誰")).extracting(MentorService.Module::name)
                .containsExactly("前端");
        assertThat(service.contactOf("陳大明")).contains("example.com");
        assertThat(service.contactOf("不存在的人")).contains("聊天頻道");
    }

    @Test
    void detectsModulesFromTheirNameOrKeywordsCaseInsensitively() {
        MentorService service = service(mock(DailyReportSqlRepository.class));

        assertThat(service.detectModules("react 的問題")).extracting(MentorService.Module::name)
                .containsExactly("前端");
        assertThat(service.detectModules("Docker 部署與前端打包")).extracting(MentorService.Module::name)
                .containsExactly("前端", "雲端 / DevOps");
        assertThat(service.detectModules("午餐吃什麼")).isEmpty();
        assertThat(service.detectModules(null)).isEmpty();
    }

    @Test
    void recommendsTheMostExperiencedColleaguesExcludingTheRequester() {
        DailyReportSqlRepository repository = mock(DailyReportSqlRepository.class);
        when(repository.countTasksByKeywords(any(), any())).thenReturn(List.of(
                new AuthorTaskCount("林小華", 9),
                new AuthorTaskCount("陳大明", 7),
                new AuthorTaskCount("張威廉", 4),
                new AuthorTaskCount("李哲宇", 2)));

        MentorService.Result result = service(repository).recommend("前端打包的問題該問誰", "林小華");

        assertThat(result.matchedModules()).containsExactly("前端");
        assertThat(result.recommendations()).extracting(MentorService.Recommendation::author)
                .containsExactly("陳大明", "張威廉", "李哲宇");
        assertThat(result.recommendations().get(0).taskCount()).isEqualTo(7);
        assertThat(result.recommendations().get(0).contact()).isEqualTo("chen@example.com");
        ArgumentCaptor<List<String>> keywords = ArgumentCaptor.forClass(List.class);
        verify(repository).countTasksByKeywords(keywords.capture(), eq(List.of("DEVELOPER", "PUBLIC")));
        assertThat(keywords.getValue()).containsExactly("React", "打包");
    }

    @Test
    void doesNotQueryReportsWhenNoModuleIsMentioned() {
        DailyReportSqlRepository repository = mock(DailyReportSqlRepository.class);

        MentorService.Result result = service(repository).recommend("這個該問誰", "林小華");

        assertThat(result.matchedModules()).isEmpty();
        assertThat(result.recommendations()).isEmpty();
        verifyNoInteractions(repository);
    }
}
