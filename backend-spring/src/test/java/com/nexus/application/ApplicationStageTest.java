package com.nexus.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.application.entity.ApplicationStage;
import com.nexus.application.entity.ApplicationStatus;
import com.nexus.user.Role;
import org.junit.jupiter.api.Test;

class ApplicationStageTest {

    @Test
    void progressesLabHodPrincipalCompleted() {
        assertThat(ApplicationStage.LAB.next()).isEqualTo(ApplicationStage.HOD);
        assertThat(ApplicationStage.HOD.next()).isEqualTo(ApplicationStage.PRINCIPAL);
        assertThat(ApplicationStage.PRINCIPAL.next()).isEqualTo(ApplicationStage.COMPLETED);
        assertThat(ApplicationStage.COMPLETED.next()).isEqualTo(ApplicationStage.COMPLETED);
    }

    @Test
    void eachStageHasExactlyOneReviewerRole() {
        assertThat(ApplicationStage.LAB.reviewer()).contains(Role.LAB);
        assertThat(ApplicationStage.HOD.reviewer()).contains(Role.HOD);
        assertThat(ApplicationStage.PRINCIPAL.reviewer()).contains(Role.PRINCIPAL);
        assertThat(ApplicationStage.COMPLETED.reviewer()).isEmpty();
        assertThat(ApplicationStage.reviewedBy(Role.STUDENT)).isEmpty();
        assertThat(ApplicationStage.reviewedBy(Role.HOD)).contains(ApplicationStage.HOD);
    }

    @Test
    void valuesMatchTheDatabaseAndNodeStrings() {
        assertThat(ApplicationStage.fromValue("principal")).contains(ApplicationStage.PRINCIPAL);
        assertThat(ApplicationStage.fromValue("Principal")).isEmpty();
        assertThat(ApplicationStatus.ACTIVE).containsExactlyInAnyOrder(ApplicationStatus.PENDING,
                ApplicationStatus.BLOCKED);
        assertThat(ApplicationStatus.fromValue("blocked")).contains(ApplicationStatus.BLOCKED);
    }
}
