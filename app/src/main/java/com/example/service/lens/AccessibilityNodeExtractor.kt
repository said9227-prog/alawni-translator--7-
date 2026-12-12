package com.example.service.lens

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.domain.model.ExtractedScreenText
import com.example.domain.model.PixelRect
import com.example.domain.model.toPixelRect
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Accessibility tree text extractor & hit-tester (Hi Translate architecture).
 * Reads UTF-8 text and exact bounding boxes directly from the focused app's UI hierarchy
 * without MediaProjection screenshots or recording prompts.
 */
object AccessibilityNodeExtractor {

  data class NodeSnapshot(
    val text: String,
    val bounds: PixelRect,
    val packageName: String = "",
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isVisible: Boolean = true,
  ) {
    val area: Long
      get() = bounds.width.toLong() * bounds.height.toLong()
  }

  fun extractAtPoint(
    service: AccessibilityService,
    screenX: Int,
    screenY: Int,
    density: Float,
  ): ExtractedScreenText? {
    val snapshots = collectVisibleNodeSnapshots(service)
    if (snapshots.isEmpty()) return null
    val tolerancePx = (24f * density.coerceAtLeast(1f)).toInt()
    val best = selectBestNodeAtPoint(snapshots, screenX, screenY, tolerancePx) ?: return null
    return ExtractedScreenText(
      text = best.text,
      bounds = best.bounds,
      packageName = best.packageName,
      isEditable = best.isEditable,
    )
  }

  fun extractVisibleScreen(
    service: AccessibilityService,
    safeViewport: PixelRect,
    maxCount: Int = 12,
  ): List<ExtractedScreenText> {
    val snapshots = collectVisibleNodeSnapshots(service)
    return selectAllVisibleNodes(snapshots, safeViewport, maxCount).map {
      ExtractedScreenText(
        text = it.text,
        bounds = it.bounds,
        packageName = it.packageName,
        isEditable = it.isEditable,
      )
    }
  }

  /**
   * Locates the live [AccessibilityNodeInfo] corresponding to an editable input field (e.g. WhatsApp EditText)
   * so [AlawniAccessibilityService] can replace its Arabic text with Indonesian in-place.
   * Caller MUST recycle the returned node after performing actions.
   */
  fun findLiveEditableNode(
    service: AccessibilityService,
    targetBounds: PixelRect,
    expectedText: String? = null,
  ): AccessibilityNodeInfo? {
    val ownPackage = service.packageName
    val rootsToVisit = collectForegroundRoots(service, ownPackage)
    if (rootsToVisit.isEmpty()) return null

    var bestNode: AccessibilityNodeInfo? = null
    var bestScore = Int.MAX_VALUE
    val rectBuffer = Rect()
    val trimmedExpected = expectedText?.trim().orEmpty()

    for (root in rootsToVisit) {
      val candidate =
        findBestEditableInSubtree(
          node = root,
          ownPackage = ownPackage,
          targetBounds = targetBounds,
          trimmedExpected = trimmedExpected,
          rectBuffer = rectBuffer,
          depth = 0,
        )
      if (candidate != null) {
        val (foundNode, foundScore) = candidate
        if (foundScore < bestScore) {
          bestNode?.let { safeRecycle(it) }
          bestNode = foundNode
          bestScore = foundScore
        } else {
          safeRecycle(foundNode)
        }
      }
    }
    return bestNode
  }

  private fun findBestEditableInSubtree(
    node: AccessibilityNodeInfo,
    ownPackage: String,
    targetBounds: PixelRect,
    trimmedExpected: String,
    rectBuffer: Rect,
    depth: Int,
  ): Pair<AccessibilityNodeInfo, Int>? {
    if (depth > 48 || !node.isVisibleToUser || node.packageName?.toString().orEmpty() == ownPackage) {
      safeRecycle(node)
      return null
    }

    var keepSelf = false
    var bestMatch: Pair<AccessibilityNodeInfo, Int>? = null

    try {
      if (node.isEditable) {
        node.getBoundsInScreen(rectBuffer)
        val b = rectBuffer.toPixelRect()
        val overlap = overlapRatio(b, targetBounds)
        val edgeDist =
          abs(b.left - targetBounds.left) +
            abs(b.top - targetBounds.top) +
            abs(b.right - targetBounds.right) +
            abs(b.bottom - targetBounds.bottom)
        val containsCenter =
          targetBounds.centerX in (b.left - 32)..(b.right + 32) &&
            targetBounds.centerY in (b.top - 32)..(b.bottom + 32)

        if (overlap >= 0.4f || containsCenter || edgeDist <= 120) {
          val showingHint =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText
          val nodeText = if (showingHint) "" else node.text?.toString()?.trim().orEmpty()
          val textMatchBonus =
            when {
              trimmedExpected.isNotEmpty() && nodeText == trimmedExpected -> -5000
              trimmedExpected.isNotEmpty() && nodeText.contains(trimmedExpected) -> -2500
              nodeText.isNotEmpty() -> -500
              else -> 0
            }
          val focusBonus = if (node.isFocused) -300 else 0
          val score = edgeDist + textMatchBonus + focusBonus
          bestMatch = node to score
          keepSelf = true
        }
      }

      val childCount = node.childCount
      for (i in 0 until childCount) {
        val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
        val childBest =
          findBestEditableInSubtree(
            node = child,
            ownPackage = ownPackage,
            targetBounds = targetBounds,
            trimmedExpected = trimmedExpected,
            rectBuffer = rectBuffer,
            depth = depth + 1,
          )
        if (childBest != null) {
          if (bestMatch == null || childBest.second < bestMatch.second) {
            bestMatch?.first?.let { old ->
              if (old === node) {
                keepSelf = false
              } else {
                safeRecycle(old)
              }
            }
            bestMatch = childBest
          } else {
            safeRecycle(childBest.first)
          }
        }
      }
      return bestMatch
    } finally {
      if (!keepSelf) {
        safeRecycle(node)
      }
    }
  }

  fun selectBestNodeAtPoint(
    nodes: List<NodeSnapshot>,
    screenX: Int,
    screenY: Int,
    tolerancePx: Int = 48,
  ): NodeSnapshot? {
    val meaningful = nodes.filter { isCandidateNode(it) }
    if (meaningful.isEmpty()) return null

    // 1. Direct pointer hit inside node bounds: prefer smallest leaf bounding box (preferring editable field on tie)
    val exactHits =
      meaningful.filter { node ->
        screenX in node.bounds.left..node.bounds.right &&
          screenY in node.bounds.top..node.bounds.bottom
      }
    if (exactHits.isNotEmpty()) {
      return exactHits.minWithOrNull(
        compareBy<NodeSnapshot> { it.area }
          .thenBy { if (it.isEditable) 0 else 1 }
          .thenBy { distanceToCenter(it.bounds, screenX, screenY) }
      )
    }

    // 2. Gentle radius hit-test (24dp) if user's circular lens rests slightly beside a short word/bubble
    val nearHits =
      meaningful.filter { node ->
        screenX in (node.bounds.left - tolerancePx)..(node.bounds.right + tolerancePx) &&
          screenY in (node.bounds.top - tolerancePx)..(node.bounds.bottom + tolerancePx)
      }
    if (nearHits.isEmpty()) return null

    return nearHits.minWithOrNull(
      compareBy<NodeSnapshot> { distanceToBoundsEdge(it.bounds, screenX, screenY) }
        .thenBy { it.area }
        .thenBy { distanceToCenter(it.bounds, screenX, screenY) }
    )
  }

  fun selectAllVisibleNodes(
    nodes: List<NodeSnapshot>,
    safeViewport: PixelRect,
    maxCount: Int = 12,
  ): List<NodeSnapshot> {
    val candidates =
      nodes
        .asSequence()
        .filter { isCandidateNode(it) }
        .filter { it.bounds.intersects(safeViewport) }
        .filter { !it.isEditable } // Avoid replacing user's active typing box in full-screen sweep
        .map { it.copy(bounds = it.bounds.clampTo(safeViewport)) }
        .filter { it.bounds.width >= 16 && it.bounds.height >= 14 }
        .sortedWith(compareBy<NodeSnapshot> { it.bounds.top }.thenBy { it.bounds.left })
        .toList()

    if (candidates.isEmpty()) return emptyList()

    // Deduplicate overlapping identical/parent-child blocks (prefer the smaller tighter block)
    val accepted = ArrayList<NodeSnapshot>(min(candidates.size, maxCount))
    for (candidate in candidates) {
      val duplicateIndex =
        accepted.indexOfFirst { existing ->
          overlapRatio(existing.bounds, candidate.bounds) > 0.65f ||
            (existing.text == candidate.text && existing.bounds.intersects(candidate.bounds))
        }
      if (duplicateIndex < 0) {
        accepted.add(candidate)
      } else if (candidate.area < accepted[duplicateIndex].area) {
        accepted[duplicateIndex] = candidate
      }
      if (accepted.size >= maxCount) break
    }
    return accepted.sortedWith(compareBy<NodeSnapshot> { it.bounds.top }.thenBy { it.bounds.left })
  }

  /**
   * Resolves actual user text from an Accessibility node while preventing empty EditText hints
   * (e.g. "Type a message") or accessibility contentDescriptions from being treated as typed text.
   */
  internal fun resolveNodeText(
    rawText: String?,
    isEditable: Boolean,
    isShowingHint: Boolean,
    contentDescription: String?,
    childCount: Int,
    className: String?,
  ): String {
    if (isEditable && isShowingHint) return ""
    val directText = if (isShowingHint) "" else rawText?.trim().orEmpty()
    if (directText.isNotEmpty()) return directText
    // Never fall back to contentDescription on editable input boxes (otherwise empty "Type a message" boxes translate!)
    if (isEditable) return ""
    val cls = className.orEmpty()
    val fallbackDesc =
      if (childCount == 0 && !cls.contains("Image", ignoreCase = true)) {
        contentDescription?.trim().orEmpty()
      } else {
        ""
      }
    return fallbackDesc
  }

  private fun isCandidateNode(node: NodeSnapshot): Boolean {
    if (!node.isVisible) return false
    if (node.bounds.width < 12 || node.bounds.height < 12) return false
    val text = node.text.trim()
    if (!OCRProcessor.isMeaningfulOcrBlock(text)) return false
    // Skip generic tiny UI labels or pure number badges
    if (text.length > 2200) return false
    return true
  }

  private fun collectForegroundRoots(
    service: AccessibilityService,
    ownPackage: String,
  ): List<AccessibilityNodeInfo> {
    val rootsToVisit = ArrayList<AccessibilityNodeInfo>()
    val windows = runCatching { service.windows }.getOrNull().orEmpty()
    if (windows.isNotEmpty()) {
      val orderedWindows =
        windows
          .asSequence()
          .filter { win ->
            win.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
              win.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
          }
          .sortedByDescending { it.layer }
          .toList()

      for (win in orderedWindows) {
        val root = runCatching { win.root }.getOrNull() ?: continue
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg == ownPackage || rootPkg == "com.android.systemui") {
          safeRecycle(root)
          continue
        }
        rootsToVisit.add(root)
      }
    }

    if (rootsToVisit.isEmpty()) {
      val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull()
      if (activeRoot != null) {
        val rootPkg = activeRoot.packageName?.toString().orEmpty()
        if (rootPkg != ownPackage && rootPkg != "com.android.systemui") {
          rootsToVisit.add(activeRoot)
        } else {
          safeRecycle(activeRoot)
        }
      }
    }
    return rootsToVisit
  }

  private fun collectVisibleNodeSnapshots(service: AccessibilityService): List<NodeSnapshot> {
    val ownPackage = service.packageName
    val collected = ArrayList<NodeSnapshot>(48)
    val rootsToVisit = collectForegroundRoots(service, ownPackage)

    val rectBuffer = Rect()
    for (i in rootsToVisit.indices) {
      val root = rootsToVisit[i]
      if (collected.isNotEmpty()) {
        safeRecycle(root)
        continue
      }
      traverseNode(root, ownPackage, rectBuffer, collected, depth = 0, recycleThisNode = true)
    }
    return collected
  }

  private fun traverseNode(
    node: AccessibilityNodeInfo,
    ownPackage: String,
    rectBuffer: Rect,
    out: MutableList<NodeSnapshot>,
    depth: Int,
    recycleThisNode: Boolean,
  ) {
    try {
      if (depth > 44) return
      if (!node.isVisibleToUser) return

      val pkg = node.packageName?.toString().orEmpty()
      if (pkg == ownPackage) return

      node.getBoundsInScreen(rectBuffer)
      val bounds = rectBuffer.toPixelRect()
      if (bounds.bottom <= 0 || bounds.right <= 0) return
      if (bounds.width >= 12 && bounds.height >= 12) {
        val showingHint =
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText
        val candidateText =
          resolveNodeText(
            rawText = node.text?.toString(),
            isEditable = node.isEditable,
            isShowingHint = showingHint,
            contentDescription = node.contentDescription?.toString(),
            childCount = node.childCount,
            className = node.className?.toString(),
          )

        if (candidateText.isNotEmpty()) {
          out.add(
            NodeSnapshot(
              text = candidateText,
              bounds = bounds,
              packageName = pkg,
              isClickable = node.isClickable,
              isEditable = node.isEditable,
              isVisible = true,
            )
          )
        }
      }

      val childCount = node.childCount
      for (i in 0 until childCount) {
        val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
        traverseNode(child, ownPackage, rectBuffer, out, depth + 1, recycleThisNode = true)
      }
    } finally {
      if (recycleThisNode) {
        safeRecycle(node)
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun safeRecycle(node: AccessibilityNodeInfo) {
    runCatching { node.recycle() }
  }

  private fun distanceToBoundsEdge(bounds: PixelRect, x: Int, y: Int): Double {
    val dx =
      when {
        x < bounds.left -> bounds.left - x
        x > bounds.right -> x - bounds.right
        else -> 0
      }
    val dy =
      when {
        y < bounds.top -> bounds.top - y
        y > bounds.bottom -> y - bounds.bottom
        else -> 0
      }
    return hypot(dx.toDouble(), dy.toDouble())
  }

  private fun distanceToCenter(bounds: PixelRect, x: Int, y: Int): Double =
    hypot((bounds.centerX - x).toDouble(), (bounds.centerY - y).toDouble())

  private fun overlapRatio(a: PixelRect, b: PixelRect): Float {
    val ix1 = max(a.left, b.left)
    val iy1 = max(a.top, b.top)
    val ix2 = min(a.right, b.right)
    val iy2 = min(a.bottom, b.bottom)
    val iw = (ix2 - ix1).coerceAtLeast(0)
    val ih = (iy2 - iy1).coerceAtLeast(0)
    val interArea = iw.toFloat() * ih.toFloat()
    if (interArea <= 0f) return 0f
    val minArea = min(a.width * a.height, b.width * b.height).coerceAtLeast(1).toFloat()
    return interArea / minArea
  }
}
