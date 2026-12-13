package com.example.ads

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

interface RewardTimeSource {
  fun elapsedRealtimeMs(): Long
  fun wallClockMs(): Long
}

object SystemRewardTimeSource : RewardTimeSource {
  override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
  override fun wallClockMs(): Long = System.currentTimeMillis()
}

enum class RewardType(
  val storageKey: String,
  val durationMs: Long,
  val extraConcurrentSlots: Int = 0,
  val hidesBannerAds: Boolean = false,
  val boostsQueuePriority: Boolean = false,
) {
  EXTRA_CONCURRENT_DOWNLOADS(
    storageKey = "extra_concurrent_downloads",
    durationMs = TimeUnit.MINUTES.toMillis(60),
    extraConcurrentSlots = 2,
  ),
  HIDE_BANNER(
    storageKey = "hide_banner",
    durationMs = TimeUnit.MINUTES.toMillis(30),
    hidesBannerAds = true,
  ),
  QUEUE_PRIORITY(
    storageKey = "queue_priority",
    durationMs = TimeUnit.MINUTES.toMillis(60),
    boostsQueuePriority = true,
  ),
}

data class ActiveReward(
  val type: RewardType,
  val grantedWallMs: Long,
  val grantedElapsedMs: Long,
  val wallExpiryMs: Long,
  val elapsedExpiryMs: Long,
  val remainingMs: Long,
) {
  val isExpired: Boolean
    get() = remainingMs <= 0L

  val remainingMinutesCeil: Int
    get() =
      if (remainingMs <= 0L) 0
      else ((remainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
}

data class RewardState(
  val activeRewards: Map<RewardType, ActiveReward> = emptyMap(),
  val extraConcurrentSlots: Int = 0,
  val isBannerHidden: Boolean = false,
  val isQueuePriorityActive: Boolean = false,
) {
  fun isActive(type: RewardType): Boolean = activeRewards.containsKey(type)

  fun remainingMs(type: RewardType): Long = activeRewards[type]?.remainingMs ?: 0L

  fun remainingMinutes(type: RewardType): Int = activeRewards[type]?.remainingMinutesCeil ?: 0
}

sealed interface GrantRewardOutcome {
  data class Granted(val reward: ActiveReward) : GrantRewardOutcome
  data object DuplicateIgnored : GrantRewardOutcome
  data object InvalidToken : GrantRewardOutcome
}

/**
 * Independent, extensible manager for optional in-app rewards unlocked via Rewarded Ads.
 *
 * Persistence combines monotonic elapsedRealtime and wall-clock boundaries so active rewards:
 * - survive app restarts reliably,
 * - cannot be artificially extended within a boot session by rolling back system time, and
 * - expire deterministically once duration elapses.
 */
class RewardManager(
  private val prefs: SharedPreferences,
  private val timeSource: RewardTimeSource = SystemRewardTimeSource,
) {

  constructor(
    context: Context,
    timeSource: RewardTimeSource = SystemRewardTimeSource,
  ) : this(
    prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    timeSource = timeSource,
  )

  private val lock = Any()
  private val _rewardState = MutableStateFlow(RewardState())
  val rewardState: StateFlow<RewardState> = _rewardState.asStateFlow()

  init {
    refreshExpirations()
  }

  fun grantReward(type: RewardType, eventToken: String): GrantRewardOutcome {
    val cleanToken = eventToken.trim()
    if (cleanToken.isEmpty()) return GrantRewardOutcome.InvalidToken

    synchronized(lock) {
      val consumedTokens = readConsumedTokens()
      if (consumedTokens.contains(cleanToken)) {
        return GrantRewardOutcome.DuplicateIgnored
      }

      val nowElapsed = timeSource.elapsedRealtimeMs()
      val nowWall = timeSource.wallClockMs()
      val existingRemaining = computeRemainingMs(type, nowElapsed, nowWall)
      val grantedDuration = type.durationMs
      // If re-earned while active via a brand-new ad event, reset full duration from now (or keep whichever is longer).
      val effectiveRemaining = maxOf(grantedDuration, existingRemaining)

      val grantedElapsedMs = nowElapsed
      val grantedWallMs = nowWall
      val elapsedExpiryMs = nowElapsed + effectiveRemaining
      val wallExpiryMs = nowWall + effectiveRemaining

      val updatedTokens = (consumedTokens + cleanToken).takeLast(MAX_CONSUMED_TOKENS).toSet()
      prefs.edit()
        .putLong(keyGrantedWall(type), grantedWallMs)
        .putLong(keyGrantedElapsed(type), grantedElapsedMs)
        .putLong(keyWallExpiry(type), wallExpiryMs)
        .putLong(keyElapsedExpiry(type), elapsedExpiryMs)
        .putStringSet(KEY_CONSUMED_TOKENS, updatedTokens)
        .apply()

      val active =
        ActiveReward(
          type = type,
          grantedWallMs = grantedWallMs,
          grantedElapsedMs = grantedElapsedMs,
          wallExpiryMs = wallExpiryMs,
          elapsedExpiryMs = elapsedExpiryMs,
          remainingMs = effectiveRemaining,
        )
      publishSnapshotLocked(nowElapsed, nowWall)
      return GrantRewardOutcome.Granted(active)
    }
  }

  fun refreshExpirations(): RewardState {
    synchronized(lock) {
      return publishSnapshotLocked(
        nowElapsed = timeSource.elapsedRealtimeMs(),
        nowWall = timeSource.wallClockMs(),
      )
    }
  }

  fun isActive(type: RewardType): Boolean = refreshExpirations().isActive(type)

  fun effectiveExtraConcurrentSlots(): Int = refreshExpirations().extraConcurrentSlots

  fun isBannerHidden(): Boolean = refreshExpirations().isBannerHidden

  fun isQueuePriorityActive(): Boolean = refreshExpirations().isQueuePriorityActive

  fun clearAllRewardsForTest() {
    synchronized(lock) {
      prefs.edit().clear().apply()
      _rewardState.value = RewardState()
    }
  }

  private fun publishSnapshotLocked(nowElapsed: Long, nowWall: Long): RewardState {
    val activeMap = linkedMapOf<RewardType, ActiveReward>()
    val editor = prefs.edit()
    var hasDirtyClear = false

    for (type in RewardType.entries) {
      val remaining = computeRemainingMs(type, nowElapsed, nowWall)
      if (remaining > 0L) {
        activeMap[type] =
          ActiveReward(
            type = type,
            grantedWallMs = prefs.getLong(keyGrantedWall(type), nowWall),
            grantedElapsedMs = prefs.getLong(keyGrantedElapsed(type), nowElapsed),
            wallExpiryMs = prefs.getLong(keyWallExpiry(type), nowWall + remaining),
            elapsedExpiryMs = prefs.getLong(keyElapsedExpiry(type), nowElapsed + remaining),
            remainingMs = remaining,
          )
      } else if (prefs.contains(keyWallExpiry(type)) || prefs.contains(keyElapsedExpiry(type))) {
        editor.remove(keyGrantedWall(type))
        editor.remove(keyGrantedElapsed(type))
        editor.remove(keyWallExpiry(type))
        editor.remove(keyElapsedExpiry(type))
        hasDirtyClear = true
      }
    }

    if (hasDirtyClear) {
      editor.apply()
    }

    val state =
      RewardState(
        activeRewards = activeMap,
        extraConcurrentSlots = activeMap.keys.sumOf { it.extraConcurrentSlots },
        isBannerHidden = activeMap.keys.any { it.hidesBannerAds },
        isQueuePriorityActive = activeMap.keys.any { it.boostsQueuePriority },
      )
    _rewardState.value = state
    return state
  }

  private fun computeRemainingMs(type: RewardType, nowElapsed: Long, nowWall: Long): Long {
    val grantedElapsed = prefs.getLong(keyGrantedElapsed(type), -1L)
    val elapsedExpiry = prefs.getLong(keyElapsedExpiry(type), -1L)
    val wallExpiry = prefs.getLong(keyWallExpiry(type), -1L)

    if (elapsedExpiry <= 0L && wallExpiry <= 0L) return 0L

    // Same boot session: trust monotonic elapsedRealtime to prevent clock rollback abuse
    val rawRemaining =
      if (grantedElapsed >= 0L && elapsedExpiry > 0L && nowElapsed >= grantedElapsed) {
        elapsedExpiry - nowElapsed
      } else if (wallExpiry > 0L) {
        // After device reboot, elapsedRealtime reset; bound by max durationMs for safety
        (wallExpiry - nowWall).coerceAtMost(type.durationMs)
      } else {
        0L
      }
    return rawRemaining.coerceIn(0L, type.durationMs)
  }

  private fun readConsumedTokens(): List<String> =
    prefs.getStringSet(KEY_CONSUMED_TOKENS, emptySet())?.toList().orEmpty()

  private fun keyGrantedWall(type: RewardType) = "reward_${type.storageKey}_granted_wall"
  private fun keyGrantedElapsed(type: RewardType) = "reward_${type.storageKey}_granted_elapsed"
  private fun keyWallExpiry(type: RewardType) = "reward_${type.storageKey}_wall_expiry"
  private fun keyElapsedExpiry(type: RewardType) = "reward_${type.storageKey}_elapsed_expiry"

  companion object {
    const val PREFS_NAME = "streamvault_rewards_prefs"
    private const val KEY_CONSUMED_TOKENS = "consumed_reward_tokens"
    private const val MAX_CONSUMED_TOKENS = 50
  }
}
