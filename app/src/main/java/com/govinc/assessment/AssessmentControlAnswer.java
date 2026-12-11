package com.govinc.assessment;

import com.govinc.catalog.SecurityControl;
import com.govinc.maturity.MaturityAnswer;

import jakarta.persistence.*;

@Entity
@Table(name = "assessment_control_answer")
public class AssessmentControlAnswer {
    /** Length of the comment column (CR-008: raised from 4096 for the comment log of the AI updates). */
    public static final int COMMENT_MAX_LENGTH = 10_000;

    @Column(length = COMMENT_MAX_LENGTH)
    private String comment; // New field for comment

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional=false)
    private SecurityControl securityControl;

    @ManyToOne(optional=true)
    private MaturityAnswer maturityAnswer;

    @Column(name = "is_override", nullable = false)
    private Boolean isOverride = false; // Indicates if this answer overrides an org service answer

    @Column(name = "is_not_applicable", nullable = false)
    private Boolean isNotApplicable = false;

    public AssessmentControlAnswer() {}

    public AssessmentControlAnswer(SecurityControl securityControl, MaturityAnswer maturityAnswer) {
        this(securityControl, maturityAnswer, null);
    }

    public AssessmentControlAnswer(SecurityControl securityControl, MaturityAnswer maturityAnswer, String comment) {
        this.securityControl = securityControl;
        this.maturityAnswer = maturityAnswer;
        this.comment = comment;
        this.isOverride = false;
    }

    public Long getId() {
        return id;
    }
    public void setId(Long id) {
        this.id = id;
    }

    public SecurityControl getSecurityControl() {
        return securityControl;
    }
    public void setSecurityControl(SecurityControl securityControl) {
        this.securityControl = securityControl;
    }

    public MaturityAnswer getMaturityAnswer() {
        return maturityAnswer;
    }
    public void setMaturityAnswer(MaturityAnswer maturityAnswer) {
        this.maturityAnswer = maturityAnswer;
    }

    // Added to support SpEL/Thymeleaf property 'answer'
    public MaturityAnswer getAnswer() {
        return getMaturityAnswer();
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public Boolean getIsOverride() {
        return isOverride != null ? isOverride : false;
    }

    public void setIsOverride(Boolean isOverride) {
        this.isOverride = isOverride != null ? isOverride : false;
    }

    public Boolean getIsNotApplicable() {
        return isNotApplicable != null ? isNotApplicable : false;
    }

    public void setIsNotApplicable(Boolean isNotApplicable) {
        this.isNotApplicable = isNotApplicable != null ? isNotApplicable : false;
    }

    /**
     * Returns the rating (score 0-100) of the maturity answer for this control (or 0 if missing)
     */
    public int getScore() {
        if (!getIsNotApplicable() && maturityAnswer != null) {
            return maturityAnswer.getRating();
        }
        return 0;
    }
}
