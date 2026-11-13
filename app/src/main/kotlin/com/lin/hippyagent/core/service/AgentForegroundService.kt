package com.lin.hippyagent.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.lin.hippyagent.R
import com.lin.hippyagent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import org.koin.core.qualifier.named
import timber.log.Timber

class AgentForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "agent_foreground_channel"
        const val CHANNEL_NAME = "Agent 运行服务"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.lin.hippyagent.action.START_AGENT"
        const val ACTION_STOP = "com.lin.hippyagent.action.STOP_AGENT"
        const val ACTION_REFRESH_NOTIFICATION = "com.lin.hippyagent.action.REFRESH_NOTIFICATION"
        const val EXTRA_AGENT_ID = "agent_id"
        const val DEFAULT_AGENT_ID = "default"

        /**
         * onStartCommand 的启动计划。
         * @param ensureForeground 入口是否必须补 startForeground（5s 前台通知时限）
         * @param returnSticky 返回 START_STICKY 还是 START_NOT_STICKY
         */
        data class StartCommandPlan(
            val ensureForeground: Boolean,
            val returnSticky: Boolean,
        )

        /**
         * 启动计划决策（纯函数，不触 Android API，供 JVM 单测直接断言）：
         * - null（START_STICKY 粘性重启）：必须补 startForeground，且仍返回 START_STICKY
         * - ACTION_START：有 agentId 补前台；缺 agentId 不补前台且返回 START_NOT_STICKY（无法知道给谁跑）
         * - ACTION_STOP：不补前台（stopSelf 即将销毁），返回 START_NOT_STICKY
         * - ACTION_REFRESH_NOTIFICATION：经 startForegroundService 进来，必须补前台，返回 START_NOT_STICKY
         * - 未知 action：维持 START_STICKY，不补前台
         */
        fun resolveStartCommand(action: String?, hasAgentId: Boolean): StartCommandPlan = when (action) {
            null -> StartCommandPlan(ensureForeground = true, returnSticky = true)
            ACTION_START ->
                if (hasAgentId) StartCommandPlan(ensureForeground = true, returnSticky = true)
                else StartCommandPlan(ensureForeground = false, returnSticky = false)
            ACTION_STOP -> StartCommandPlan(ensureForeground = false, returnSticky = false)
            ACTION_REFRESH_NOTIFICATION -> StartCommandPlan(ensureForeground = true, returnSticky = false)
            else -> StartCommandPlan(ensureForeground = false, returnSticky = true)
        }

        /** 前台服务运行状态。onCreate 置 true，onDestroy 置 false。供 TileService / Widget 查询。 */
        @Volatile
        @JvmStatic
        var isRunning: Boolean = false
            private set

        fun start(context: Context, agentId: String) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_AGENT_ID, agentId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            // 用 stopService 而不是 startService：Android O+ 后台 startService 会抛 IllegalStateException，
            // 且 ACTION_STOP 走 startForegroundService 会触发「未在 5s 内 startForeground」的崩溃判定。
            context.stopService(Intent(context, AgentForegroundService::class.java))
        }

        /** 切换运行状态：运行中→停止，停止→启动（用 default agentId） */
        fun toggle(context: Context, agentId: String = "default") {
            if (isRunning) stop(context) else start(context, agentId)
        }

        /** 供外部（Tile/Widget）调用的静态刷新入口：通过 startForegroundService 触发 onStartCommand */
        fun refreshNotification(context: Context) {
            if (!isRunning) return
            runCatching {
                val intent = Intent(context, AgentForegroundService::class.java).apply {
                    action = ACTION_REFRESH_NOTIFICATION
                }
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            }
        }
    }

    private var runningAgentId: String? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        isRunning = true
        Timber.i("AgentForegroundService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // 只有 ACTION_START 从 intent 读 agentId；粘性重启 / REFRESH 用 runningAgentId 兜底
        val agentIdExtra: String? = if (action == ACTION_START) intent?.getStringExtra(EXTRA_AGENT_ID) else null
        val plan = resolveStartCommand(action, agentIdExtra != null)
        if (plan.ensureForeground) {
            // 入口统一补 startForeground（同步 fallback，避免主线程阻塞 / ANR）：
            // 粘性重启 / START / REFRESH 都必须在 5s 内出前台通知，
            // 否则系统判 ForegroundServiceDidNotStartInTimeException。
            val agentId = agentIdExtra ?: runningAgentId ?: DEFAULT_AGENT_ID
            runningAgentId = agentId
            startForeground(NOTIFICATION_ID, buildSimpleFallbackNotification(agentId))
            // 异步刷新为 enhanced 通知（含 model / cron 多行）
            launchRefreshEnhanced(agentId)
            if (action == null) {
                Timber.i("Agent foreground service restored after sticky restart: $agentId")
            } else {
                Timber.i("Agent foreground service foreground ensured: action=$action agentId=$agentId")
            }
        }
        when (action) {
            ACTION_STOP -> {
                stopSelf()
                Timber.i("Agent foreground service stopped")
            }
            else -> Unit
        }
        return if (plan.returnSticky) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runningAgentId = null
        isRunning = false
        super.onDestroy()
        Timber.i("AgentForegroundService destroyed")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Agent 后台运行通知"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    /**
     * 异步刷新为 enhanced 通知（含 model / cron 多行）。
     *
     * 协程合规：复用 Koin 注册的 applicationScope，不自建 CoroutineScope；
     * buildEnhancedForegroundNotification 内部已改为 suspend，主线程不阻塞。
     */
    private fun launchRefreshEnhanced(agentId: String) {
        runCatching {
            val appScope = GlobalContext.get().get<CoroutineScope>(named("applicationScope"))
            appScope.launch {
                runCatching {
                    val ns = GlobalContext.get().get<com.lin.hippyagent.core.notification.HippyAgentNotificationService>()
                    val notification = ns.buildEnhancedForegroundNotification(this@AgentForegroundService, agentId)
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, notification)
                }.onFailure { Timber.w(it, "launchRefreshEnhanced failed") }
            }
        }.onFailure { Timber.w(it, "applicationScope not resolved") }
    }

    /** fallback 简化通知：仅显示运行状态，不查 ModelManager（避免冷启动阻塞） */
    private fun buildSimpleFallbackNotification(agentId: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AgentForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_fallback_title))
            .setContentText(getString(R.string.notification_fallback_content, agentId))
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notification_fallback_stop),
                stopPendingIntent
            )
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    /**
     * 主动刷新前台通知（供 Tile/Widget 触发状态变化后调用）。
     *
     * 协程合规：fire-and-forget，由 applicationScope 异步刷新 enhanced；
     * 主线程立即返回，避免阻塞调用方（Tile/Widget onUpdate 在主线程）。
     */
    fun refreshNotification() {
        if (!isRunning) return
        val agentId = runningAgentId ?: "default"
        launchRefreshEnhanced(agentId)
    }
}

