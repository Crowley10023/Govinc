package com.govinc.assessment;

import com.govinc.maturity.MaturityAnswer;

/** Maturity answer a control inherits from an org service assessment. */
class OrgServiceInheritance {
    final MaturityAnswer answer;
    final int percent;
    final String orgServiceName;
    final String comment;

    OrgServiceInheritance(MaturityAnswer answer, int percent, String orgServiceName, String comment) {
        this.answer = answer;
        this.percent = percent;
        this.orgServiceName = orgServiceName;
        this.comment = comment;
    }
}
