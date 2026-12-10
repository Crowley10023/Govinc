package com.govinc;

import com.govinc.assessment.*;
import com.govinc.catalog.SecurityControl;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.process.event.StatusChangeOrigin;
import com.govinc.user.User;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AssessmentDirectReviewTaskTest {
    @Mock AssessmentUrlsService urlsService;
    @Mock AssessmentDetailsService detailsService;
    @Mock AssessmentRepository assessmentRepository;
    @Mock org.springframework.context.ApplicationEventPublisher eventPublisher;

    /**
     * CR-007 C7-31 (was: creates one creator task only on a successful review transition): the transition no longer
     * creates the task itself; it publishes exactly one OPEN to REVIEW event (origin DIRECT), which the seeded process
     * "Assessment ready for review" turns into the task (see {@code ReviewProcessIntegrationTest}).
     */
    @Test
    void publishesOneReviewEventOnlyOnSuccessfulReviewTransition() {
        // CR-006 PE-10: the controller now delegates the status change to the central transition service,
        // so the controller gets a real service (with the same mocked collaborators) instead of the mocks.
        AssessmentStatusTransitionService transitions = new AssessmentStatusTransitionService();
        ReflectionTestUtils.setField(transitions, "assessmentRepository", assessmentRepository);
        ReflectionTestUtils.setField(transitions, "eventPublisher", eventPublisher);
        AssessmentDirectController controller = new AssessmentDirectController();
        ReflectionTestUtils.setField(controller, "assessmentUrlsService", urlsService);
        ReflectionTestUtils.setField(controller, "assessmentDetailsService", detailsService);
        ReflectionTestUtils.setField(controller, "assessmentRepository", assessmentRepository);
        ReflectionTestUtils.setField(controller, "statusTransitionService", transitions);
        User creator = new User();
        creator.setId(7L);
        Assessment assessment = new Assessment();
        assessment.setId(1L);
        assessment.setName("Example");
        assessment.setCreatedBy(creator);
        assessment.setStatus(AssessmentStatus.OPEN);
        AssessmentUrls url = new AssessmentUrls();
        url.setAssessment(assessment);
        AssessmentDetails details = new AssessmentDetails();
        details.getControlAnswers().add(new AssessmentControlAnswer(new SecurityControl(), new MaturityAnswer()));
        when(urlsService.findByObfuscated("link")).thenReturn(Optional.of(url));
        when(assessmentRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(assessment));
        when(detailsService.findByAssessmentId(1L)).thenReturn(Optional.of(details));

        assertThat(controller.finalizeAssessmentDirect("link", new MockHttpSession()).getStatusCode().value()).isEqualTo(200);
        assertThat(controller.finalizeAssessmentDirect("link", new MockHttpSession()).getStatusCode().value()).isEqualTo(409);
        verify(eventPublisher, times(1)).publishEvent(argThat((Object event) ->
                event instanceof AssessmentStatusChangedEvent changed
                        && changed.assessmentId().equals(1L)
                        && changed.from() == AssessmentStatus.OPEN
                        && changed.to() == AssessmentStatus.REVIEW
                        && changed.origin() == StatusChangeOrigin.DIRECT));
    }
}