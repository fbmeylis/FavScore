package com.fbmeylis.favscore

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Background updates:
 *  - a full refresh every 30 minutes,
 *  - a one-minute "tick" while a favourite team is playing,
 *  - a wake-up at the next kick-off so live tracking starts on time.
 */
object Sched {
    private const val PERIODIC = "favscore-periodic"
    private const val NOW = "favscore-now"
    private const val TICK_A = "favscore-tick-a"
    private const val TICK_B = "favscore-tick-b"

    private val online: Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun ensurePeriodic(ctx: Context) {
        val req = PeriodicWorkRequest.Builder(RefreshWorker::class.java, 30, TimeUnit.MINUTES)
            .setConstraints(online)
            .setInputData(Data.Builder().putString("name", PERIODIC).build())
            .build()
        WorkManager.getInstance(ctx)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun refreshNow(ctx: Context) {
        val req = OneTimeWorkRequest.Builder(RefreshWorker::class.java)
            .setConstraints(online)
            .setInputData(Data.Builder().putString("name", NOW).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /** Called at the end of every refresh to plan the next short-interval update, if one is needed. */
    fun planTick(ctx: Context, runningAs: String?, boards: List<Board>) {
        val now = System.currentTimeMillis()
        val hot = boards.any { it.isHot(now) }
        val nextKick = boards.mapNotNull { it.next }
            .filter { it.timeValid && it.time > now }
            .minOfOrNull { it.time }
        val delay: Long = when {
            hot -> 60_000L
            nextKick != null && nextKick - now < 12 * 3600_000L -> (nextKick - now - 4 * 60_000L).coerceAtLeast(60_000L)
            else -> return
        }
        // Alternate between two names so a running tick never replaces (cancels) itself.
        val name = if (runningAs == TICK_A) TICK_B else TICK_A
        val req = OneTimeWorkRequest.Builder(RefreshWorker::class.java)
            .setConstraints(online)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(Data.Builder().putString("name", name).putBoolean("hot", hot).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, req)
    }
}

class RefreshWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val app = applicationContext
        val name = inputData.getString("name")
        val hotOnly = inputData.getBoolean("hot", false)
        val boards = try {
            Repo.refresh(app, hotOnly)
        } catch (e: Exception) {
            Store.boards(app)
        }
        Sched.planTick(app, name, boards)
        return Result.success()
    }
}
