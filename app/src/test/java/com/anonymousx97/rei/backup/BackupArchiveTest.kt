package com.anonymousx97.rei.backup

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.KeyCipher
import com.anonymousx97.rei.manager.RamPolicy
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.module.ModuleEnvStore
import com.anonymousx97.rei.module.ModuleOverride
import com.anonymousx97.rei.module.ModuleOverridesStore
import com.anonymousx97.rei.module.ModuleStore
import com.anonymousx97.rei.task.ScheduledJob
import com.anonymousx97.rei.task.TaskStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BackupArchiveTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeCipher : KeyCipher {
        override val available = true
        override fun encrypt(plainText: String) = "enc:$plainText"
        override fun decrypt(encrypted: String) = encrypted.removePrefix("enc:").takeIf { encrypted.startsWith("enc:") }
    }

    @Test
    fun exportAndRestore_mergesUserDataReEncryptsEnvAndForcesGlobalPause() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val srcRoot = File(tmp.root, "src_python").apply { mkdirs() }
        val dstRoot = File(tmp.root, "dst_python").apply { mkdirs() }

        val srcStore = ModuleStore(srcRoot).apply { seedAllDefaults() }
        val dstStore = ModuleStore(dstRoot).apply { seedAllDefaults() }
        File(srcRoot, "plugins/hello.py").writeText("ID = 'hello'\n# v1")
        File(dstRoot, "plugins/keep_me.py").writeText("ID = 'keep_me'\n")

        val srcEnv = ModuleEnvStore(ctx.getSharedPreferences("src_env", Context.MODE_PRIVATE), FakeCipher())
        val dstEnv = ModuleEnvStore(ctx.getSharedPreferences("dst_env", Context.MODE_PRIVATE), FakeCipher())
        srcEnv.set("hello", "API_KEY", "s3cr3t-value")

        val srcOv = ModuleOverridesStore(
            ctx.getSharedPreferences("src_ov", Context.MODE_PRIVATE),
            ctx.getSharedPreferences("src_rt", Context.MODE_PRIVATE)
        )
        val dstOv = ModuleOverridesStore(
            ctx.getSharedPreferences("dst_ov", Context.MODE_PRIVATE),
            ctx.getSharedPreferences("dst_rt", Context.MODE_PRIVATE)
        )
        srcOv.setOverride("hello", ModuleOverride(enabled = false, apps = setOf("com.whatsapp")))

        val srcTasks = TaskStore(ctx.getSharedPreferences("src_tasks", Context.MODE_PRIVATE))
        val dstTasks = TaskStore(ctx.getSharedPreferences("dst_tasks", Context.MODE_PRIVATE))
        srcTasks.put(ScheduledJob(id = "j1", taskId = "t1", kind = "interval", value = "3600", source = ScheduledJob.SOURCE_USER))

        val srcGuard = SecurityGuard(ctx.getSharedPreferences("src_settings", Context.MODE_PRIVATE), ctx.packageName)
        val dstGuard = SecurityGuard(ctx.getSharedPreferences("dst_settings", Context.MODE_PRIVATE), ctx.packageName)
        srcGuard.setPaused(false)
        srcGuard.setAppAllowed("com.whatsapp", true)
        dstGuard.setPaused(false)

        val srcCmd = CommandManager(ctx)
        val dstCmd = CommandManager(ctx)
        val srcRam = RamPolicy(ctx.getSharedPreferences("src_settings", Context.MODE_PRIVATE), 256)
        val dstRam = RamPolicy(ctx.getSharedPreferences("dst_settings", Context.MODE_PRIVATE), 256)

        val encFile = File(tmp.root, "backup.json.aes")
        val exporter = BackupExporter(
            srcRoot, srcStore, srcEnv, srcOv, srcTasks, srcCmd, srcGuard, srcRam,
            isDumpHelperEnabled = { true },
            appVersionName = "1.0.0",
            appVersionCode = 1
        )
        val expRes = exporter.exportToFile(
            encFile,
            setOf(BackupScope.PLUGINS, BackupScope.ENV, BackupScope.OVERRIDES, BackupScope.TASKS_META, BackupScope.SETTINGS),
            "pass123".toCharArray(),
            iterations = 10_000
        )
        assertEquals(1 + ModuleStore.DEFAULT_PLUGINS.size, expRes.fileCount)
        assertEquals(1, expRes.envKeyCount)
        assertFalse(encFile.readText().contains("s3cr3t-value"))

        val restorer = BackupRestorer(
            dstRoot, dstStore, dstEnv, dstOv, dstTasks, dstCmd, dstGuard, dstRam,
            setDumpHelperEnabled = {},
            appVersionName = "1.1.0",
            appVersionCode = 2
        )
        val plan = restorer.inspectAndPlan(encFile, "pass123".toCharArray())
        assertTrue(plan.isVersionDifferent)
        assertEquals(1, plan.envKeyCount)
        assertEquals(1, plan.overrideCount)
        assertEquals(1, plan.taskJobCount)

        val res = restorer.applyRestore(
            encFile,
            "pass123".toCharArray(),
            selectedScopes = plan.presentScopes,
            forceDivergedBundled = false,
            stageDir = File(tmp.root, "stage")
        )
        assertEquals(1, res.writtenFiles)
        assertEquals(1, res.restoredEnvKeys)
        assertTrue(res.globalPausedForced)
        assertTrue(dstGuard.isPaused())
        assertEquals("s3cr3t-value", dstEnv.get("hello", "API_KEY"))
        assertTrue(File(dstRoot, "plugins/hello.py").isFile)
        assertTrue(File(dstRoot, "plugins/keep_me.py").isFile)
        assertEquals(false, dstOv.getOverride("hello")?.enabled)
        assertEquals("t1", dstTasks.get("j1")?.taskId)
    }

    @Test
    fun pathTraversalEntry_isRejected() {
        assertFalse(BackupIo.isSafeRelativeBackupPath("../evil.py"))
        assertFalse(BackupIo.isSafeRelativeBackupPath("plugins/../evil.py"))
        assertFalse(BackupIo.isSafeRelativeBackupPath("/abs/path.py"))
        assertFalse(BackupIo.isSafeRelativeBackupPath("plugins\\win.py"))
        assertFalse(BackupIo.isSafeRelativeBackupPath("standalone.py"))
        assertTrue(BackupIo.isSafeRelativeBackupPath("plugins/good.py"))
        assertTrue(BackupIo.isSafeRelativeBackupPath("packages/pkg/sub/mod.py"))
    }
}
