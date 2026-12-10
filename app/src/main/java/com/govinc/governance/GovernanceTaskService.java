package com.govinc.governance;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.catalog.SecurityControlDomainRepository;
import com.govinc.process.event.GovernanceTaskStatusChangedEvent;
import com.govinc.process.event.StatusChangeOrigin;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class GovernanceTaskService {

    @Autowired
    private GovernanceTaskRepository taskRepository;

    @Autowired
    private GovernanceProjectRepository projectRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SecurityControlRepository securityControlRepository;

    @Autowired
    private SecurityCatalogRepository securityCatalogRepository;

    @Autowired
    private SecurityControlDomainRepository securityControlDomainRepository;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    public List<GovernanceTask> findAll() {
        return taskRepository.findAll();
    }

    public Optional<GovernanceTask> findById(Long id) {
        return taskRepository.findById(id);
    }

    public List<GovernanceTask> findByAssignedUser(Long userId) {
        return taskRepository.findByAssignedUserId(userId);
    }

    public List<GovernanceTask> findByProject(Long projectId) {
        return taskRepository.findByProjectId(projectId);
    }

    public GovernanceTask save(GovernanceTask task) {
        return taskRepository.save(task);
    }

    public GovernanceTask createAssessmentReviewTask(com.govinc.assessment.Assessment assessment) {
        User creator = assessment.getCreatedBy();
        String title = "Assessment ready for review: " + assessment.getName();
        if (title.length() > 255) title = title.substring(0, 255);
        GovernanceTask task = new GovernanceTask();
        task.setTitle(title);
        task.setDescription("The assessment '" + assessment.getName() + "' is ready for review.");
        task.setAssignedUser(creator);
        task.setCreatedBy(creator);
        task.setAssessment(assessment);
        return saveNewTask(task);
    }

    public GovernanceTask createTask(String title, String description, Long assignedUserId,
                                     Long securityControlId, Long securityCatalogId,
                                     Long securityControlDomainId, Long projectId,
                                     String dueDateStr, User createdBy) {
        GovernanceTask task = new GovernanceTask();
        task.setTitle(title);
        task.setDescription(description);
        task.setStatus(TaskStatus.IDENTIFIED);
        task.setCreatedBy(createdBy);

        if (assignedUserId != null) {
            userRepository.findById(assignedUserId).ifPresent(task::setAssignedUser);
        }
        if (securityControlId != null) {
            securityControlRepository.findById(securityControlId).ifPresent(task::setSecurityControl);
        }
        if (securityCatalogId != null) {
            securityCatalogRepository.findById(securityCatalogId).ifPresent(task::setSecurityCatalog);
        }
        if (securityControlDomainId != null) {
            securityControlDomainRepository.findById(securityControlDomainId).ifPresent(task::setSecurityControlDomain);
        }
        if (projectId != null) {
            projectRepository.findById(projectId).ifPresent(task::setProject);
        }
        if (dueDateStr != null && !dueDateStr.isBlank()) {
            task.setDueDate(java.time.LocalDate.parse(dueDateStr));
        }

        return saveNewTask(task);
    }

    private GovernanceTask saveNewTask(GovernanceTask task) {
        GovernanceTask saved = taskRepository.save(task);
        User assignee = saved.getAssignedUser();
        User creator = saved.getCreatedBy();
        if (assignee != null && assignee.isMailForNewTasks()
                && assignee.getEmail() != null && !assignee.getEmail().isBlank()) {
            eventPublisher.publishEvent(new NewTaskNotification(
                    assignee.getEmail(), creator != null ? creator.getEmail() : null, saved.getTitle()));
        }
        return saved;
    }

    /**
     * The single place that changes a task's status by id. Publishes a {@link GovernanceTaskStatusChangedEvent}
     * inside the transaction when the status really changes. An unknown task id is a silent no-op.
     */
    @Transactional
    public void changeStatus(Long taskId, TaskStatus status, User actor, StatusChangeOrigin origin, Long processRunId) {
        taskRepository.findById(taskId).ifPresent(task -> {
            TaskStatus from = task.getStatus();
            task.setStatus(status);
            taskRepository.save(task);
            publishStatusChange(task, from, actor, origin, processRunId);
        });
    }

    /** Saves a task whose fields (possibly including the status) were edited; publishes the event on a status change. */
    @Transactional
    public GovernanceTask update(GovernanceTask task, TaskStatus previousStatus, User actor, StatusChangeOrigin origin) {
        GovernanceTask saved = taskRepository.save(task);
        publishStatusChange(saved, previousStatus, actor, origin, null);
        return saved;
    }

    private void publishStatusChange(GovernanceTask task, TaskStatus from, User actor, StatusChangeOrigin origin, Long processRunId) {
        if (from == task.getStatus()) {
            return;
        }
        eventPublisher.publishEvent(new GovernanceTaskStatusChangedEvent(UUID.randomUUID(), task.getId(), from,
                task.getStatus(), actor != null ? actor.getId() : null, origin, processRunId));
    }

    public void delete(Long id) {
        taskRepository.deleteById(id);
    }
}
