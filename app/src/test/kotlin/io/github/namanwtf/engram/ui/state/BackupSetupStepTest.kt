package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.backup.BackupHealth
import org.junit.Assert.assertEquals
import org.junit.Test

/** The setup guide's backup step follows the backup's health (D120, D135). */
class BackupSetupStepTest {
    @Test fun noFolderOrLateBackupsAreNeededAChosenFolderIsDone() {
        assertEquals(StepStatus.NEEDED, backupSetupStatus(BackupHealth.Status.OFF))
        assertEquals(StepStatus.NEEDED, backupSetupStatus(BackupHealth.Status.LATE))
        assertEquals(StepStatus.DONE, backupSetupStatus(BackupHealth.Status.NEVER))
        assertEquals(StepStatus.DONE, backupSetupStatus(BackupHealth.Status.CURRENT))
        // the step is never "coming" once automatic backup exists
        val steps = SetupGuide.steps(SetupFacts(backupFolder = backupSetupStatus(BackupHealth.Status.OFF)))
        assertEquals(StepStatus.NEEDED, steps.single { it.id == StepId.BACKUP_FOLDER }.status)
    }
}
