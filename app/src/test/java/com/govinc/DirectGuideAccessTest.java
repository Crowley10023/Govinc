package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentUrls;
import com.govinc.assessment.AssessmentUrlsService;
import com.govinc.assessment.AnsweringGuideService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The anonymous AI guide of the assessment direct link requires and validates the direct-link token. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DirectGuideAccessTest {

    private static final String QUESTIONS_BODY = "{\"controlId\":1,\"controlName\":\"Access control\",\"controlDetail\":\"d\"}";

    @Autowired private MockMvc mockMvc;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentUrlsService assessmentUrlsService;
    @MockBean private AnsweringGuideService answeringGuideService;

    @BeforeEach
    void stubGuide() {
        when(answeringGuideService.getAnsweringGuide(anyLong(), anyString(), any()))
                .thenReturn(Map.of("success", true, "questions", java.util.List.of("Q1?")));
    }

    private AssessmentUrls newDirectLink(boolean guideVisible, AssessmentStatus status) {
        Assessment assessment = new Assessment(null, LocalDate.now(), "Guide gate " + System.nanoTime(), status);
        assessment.setGuideVisibleInDirect(guideVisible);
        assessment = assessmentRepository.save(assessment);
        return assessmentUrlsService.createOrReplaceUrl(assessment.getId());
    }

    private MockHttpServletRequestBuilder questions(String token, String remoteAddr) {
        return post("/assessment-direct/{t}/guide/questions", token)
                .with(request -> { request.setRemoteAddr(remoteAddr); return request; })
                .contentType(MediaType.APPLICATION_JSON).content(QUESTIONS_BODY);
    }

    @Test
    void legacyTokenlessEndpointsAreNoLongerPublic() throws Exception {
        // "questions" and "summary" are no longer public; "answer" now hits the per-token answer endpoint with the
        // unknown token "guide" and never reaches the AI.
        for (String path : new String[] {"questions", "summary"}) {
            mockMvc.perform(post("/assessment-direct/guide/" + path)
                            .contentType(MediaType.APPLICATION_JSON).content(QUESTIONS_BODY))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(post("/assessment-direct/guide/answer")
                        .contentType(MediaType.APPLICATION_JSON).content(QUESTIONS_BODY))
                .andExpect(result -> org.assertj.core.api.Assertions.assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("Q1?"));
        verify(answeringGuideService, never()).getAnsweringGuide(anyLong(), anyString(), any());
        verify(answeringGuideService, never()).proposeAnswerFromGuide(any(), any(), any(), any(), any());
        verify(answeringGuideService, never()).generateAnswerSummary(any(), any(), any(), any());
    }

    @Test
    void unknownTokenIsRejectedWithoutCallingTheAi() throws Exception {
        mockMvc.perform(questions("no-such-token", "10.0.0.1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
        verify(answeringGuideService, never()).getAnsweringGuide(anyLong(), anyString(), any());
    }

    @Test
    void validTokenWithGuideEnabledReachesTheAnonymousAi() throws Exception {
        AssessmentUrls link = newDirectLink(true, AssessmentStatus.OPEN);
        mockMvc.perform(questions(link.getUrl(), "10.0.0.2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[0]").value("Q1?"));
    }

    @Test
    void guideDisabledClosedExpiredAndPasswordLockedLinksAreRejected() throws Exception {
        AssessmentUrls hidden = newDirectLink(false, AssessmentStatus.OPEN);
        mockMvc.perform(questions(hidden.getUrl(), "10.0.0.3")).andExpect(status().isForbidden());

        AssessmentUrls closed = newDirectLink(true, AssessmentStatus.CLOSED);
        mockMvc.perform(questions(closed.getUrl(), "10.0.0.3")).andExpect(status().isLocked());

        AssessmentUrls expired = newDirectLink(true, AssessmentStatus.OPEN);
        Assessment expiredAssessment = assessmentRepository.findById(expired.getAssessment().getId()).orElseThrow();
        expiredAssessment.setUrlExpirationDate(LocalDate.now().minusDays(1));
        assessmentRepository.save(expiredAssessment);
        mockMvc.perform(questions(expired.getUrl(), "10.0.0.3")).andExpect(status().isGone());

        AssessmentUrls locked = newDirectLink(true, AssessmentStatus.OPEN);
        assessmentUrlsService.setPassword(locked.getId(), "s3cret");
        mockMvc.perform(questions(locked.getUrl(), "10.0.0.3")).andExpect(status().isUnauthorized());

        verify(answeringGuideService, never()).getAnsweringGuide(anyLong(), anyString(), any());
    }

    @Test
    void aiCallsArePerTokenAndAddressRateLimited() throws Exception {
        AssessmentUrls link = newDirectLink(true, AssessmentStatus.OPEN);
        for (int i = 0; i < 30; i++) {
            mockMvc.perform(questions(link.getUrl(), "10.0.0.4")).andExpect(status().isOk());
        }
        mockMvc.perform(questions(link.getUrl(), "10.0.0.4"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").isNotEmpty());
        // another client of the same link keeps its own budget
        mockMvc.perform(questions(link.getUrl(), "10.0.0.5")).andExpect(status().isOk());
    }
}
