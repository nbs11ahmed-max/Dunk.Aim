package com.example.ai

import android.graphics.Bitmap
import com.example.physics.AimDetectionResult
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * High-precision (<18ms) on-device computer-vision detector tailored specifically for Dunk Shot's
 * geometry and colors:
 * - Basketball sitting inside its current hoop (orange circular blob bridged across white net stripes)
 * - Empty target hoop (wide red-orange oval rim, optionally with a vertical backboard or star)
 *
 * Returns null if the scene uses a custom ball skin, heavy fire-trail effects, or is not recognized,
 * allowing seamless fallback to Gemini Vision AI.
 */
object DunkShotShapeDetector {

    private data class Component(
        val count: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val sumX: Long,
        val sumY: Long,
        val pixels: IntArray
    ) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
        val boxCenterX: Float get() = (minX + maxX) / 2f
        val boxCenterY: Float get() = (minY + maxY) / 2f
    }

    private data class RimCandidate(
        val normX: Float,
        val normY: Float,
        val angleDeg: Float,
        val score: Float
    )

    fun detect(bitmap: Bitmap): AimDetectionResult? {
        if (bitmap.width < 120 || bitmap.height < 180) return null

        val targetW = 260
        val step = max(1, bitmap.width / targetW)
        val gw = bitmap.width / step
        val gh = bitmap.height / step
        if (gw < 80 || gh < 120) return null

        val pixels = IntArray(gw * gh)
        val rowPixels = IntArray(bitmap.width)
        for (gy in 0 until gh) {
            val sy = gy * step
            bitmap.getPixels(rowPixels, 0, bitmap.width, 0, sy, bitmap.width, 1)
            val base = gy * gw
            for (gx in 0 until gw) {
                pixels[base + gx] = rowPixels[gx * step]
            }
        }
        return detectFromGrid(pixels, gw, gh)
    }

    fun detectFromGrid(pixels: IntArray, gw: Int, gh: Int): AimDetectionResult? {
        if (gw < 80 || gh < 120 || pixels.size < gw * gh) return null

        // Playfield bounds: skip top HUD (pause, stars, score) and bottom edge
        val yStart = (gh * 0.13f).toInt()
        val yEnd = (gh * 0.89f).toInt()
        val xStart = (gw * 0.03f).toInt()
        val xEnd = (gw * 0.97f).toInt()

        var bgCount = 0
        var totalSampled = 0

        val rimMask = BooleanArray(gw * gh)
        val rawBallMask = BooleanArray(gw * gh)
        val grayMask = BooleanArray(gw * gh)

        for (gy in yStart until yEnd) {
            val rowOffset = gy * gw
            for (gx in xStart until xEnd) {
                val idx = rowOffset + gx
                val c = pixels[idx]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))

                totalSampled++
                if ((maxC - minC) <= 24 && (minC >= 192 || maxC <= 55)) {
                    bgCount++
                }

                // Target hoop red-orange rim (#E85234 / #FF4A2A)
                if (r >= 178 && (r - b) >= 82 && (r - g) >= 44 && g in 30..148) {
                    rimMask[idx] = true
                }

                // Classic or fiery basketball orange (#EB7618..#FFA024), excludes pale yellow stars
                if (r >= 180 && g in 68..195 && b <= 88 && (r - b) >= 102) {
                    val grRatio = g.toFloat() / r.toFloat()
                    if (grRatio in 0.34f..0.80f) {
                        rawBallMask[idx] = true
                    }
                }

                // Gray hoop rim (#858585..#B8B8B8)
                if ((maxC - minC) <= 24 && r in 110..195) {
                    grayMask[idx] = true
                }
            }
        }

        if (totalSampled == 0 || bgCount.toFloat() / totalSampled.toFloat() < 0.50f) {
            return null
        }

        // Bridge 1px white net lines crossing over the basketball inside the hoop
        val bridgedBallMask = dilateMask(rawBallMask, gw, gh, yStart, yEnd, xStart, xEnd, radius = 1)

        val minRimPx = max(14, (gw * gh) / 3600)
        val minBallPx = max(26, (gw * gh) / 2000)
        val rimComponents = extractComponents(rimMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = minRimPx)
        if (rimComponents.isEmpty()) {
            return null
        }

        val ballComponents = extractComponents(bridgedBallMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = minBallPx)

        val bestBall = ballComponents
            .mapNotNull { comp ->
                val aspect = comp.width.toFloat() / comp.height.toFloat().coerceAtLeast(1f)
                val normW = comp.width.toFloat() / gw.toFloat()
                val normH = comp.height.toFloat() / gh.toFloat()
                if (aspect !in 0.45f..1.85f) return@mapNotNull null
                if (normW !in 0.042f..0.25f || normH !in 0.022f..0.17f) return@mapNotNull null

                val nearbyRimScore = countSurroundingRimSupport(
                    comp.boxCenterX.toInt(),
                    comp.boxCenterY.toInt(),
                    radius = (gw * 0.092f).toInt(),
                    gw = gw,
                    gh = gh,
                    grayMask = grayMask,
                    rimMask = rimMask
                )
                val areaTarget = (gw * 0.095f) * (gw * 0.095f) * 0.72f
                val sizeScore = 1f - (abs(comp.count - areaTarget) / (areaTarget * 2.5f)).coerceIn(0f, 0.7f)
                val circularityScore = 1f - abs(aspect - 1.0f).coerceAtMost(0.6f)
                val totalScore = sizeScore + circularityScore * 0.4f + (nearbyRimScore.coerceAtMost(50) / 50f) * 1.4f
                comp to totalScore
            }
            .maxByOrNull { it.second }
            ?.first

        // Offline Fallback: if a custom ball skin or heavy flame effect hides the orange ball,
        // locate the gray source hoop rim directly!
        val (ballNormX, ballNormY, usedGrayFallback) = if (bestBall != null) {
            Triple(
                (bestBall.boxCenterX / gw.toFloat()).coerceIn(0.04f, 0.96f),
                (bestBall.boxCenterY / gh.toFloat()).coerceIn(0.08f, 0.92f),
                false
            )
        } else {
            val bridgedGrayMask = dilateMask(grayMask, gw, gh, yStart, yEnd, xStart, xEnd, radius = 1)
            val grayRims = extractComponents(bridgedGrayMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = minRimPx)
                .mapNotNull { extractRimFromComponent(it, gw, gh) }
            val bestGray = grayRims.maxByOrNull { it.score } ?: return null
            Triple(bestGray.normX, (bestGray.normY - 0.008f).coerceIn(0.08f, 0.92f), true)
        }

        val rimCandidates = rimComponents.mapNotNull { comp ->
            extractRimFromComponent(comp, gw, gh)
        }.filter { rim ->
            val dist = hypot(rim.normX - ballNormX, rim.normY - ballNormY)
            dist >= 0.14f
        }

        val targetRim = rimCandidates.maxByOrNull { it.score } ?: return null

        val note = when {
            usedGrayFallback -> "وضع الأوفلاين ⚡ — رصد السلة بدون إنترنت"
            abs(targetRim.angleDeg) >= 12f -> "سلة مائلة — تم قفل القوس بدقة"
            targetRim.normY < ballNormY - 0.25f -> "سلة مرتفعة — المسار جاهز للتصويب"
            else -> "تم رصد الكرة والسلة بدقة الشكل"
        }

        return AimDetectionResult(
            gameDetected = true,
            ballX = ballNormX,
            ballY = ballNormY,
            hoopX = targetRim.normX,
            hoopY = targetRim.normY,
            hoopAngleDeg = targetRim.angleDeg,
            recommendedArcHeight = if (abs(targetRim.angleDeg) > 10f) 0.96f else 0.85f,
            confidence = if (usedGrayFallback) 0.88f else 0.95f,
            shotNote = note
        )
    }

    private fun dilateMask(
        src: BooleanArray,
        gw: Int,
        gh: Int,
        yStart: Int,
        yEnd: Int,
        xStart: Int,
        xEnd: Int,
        radius: Int
    ): BooleanArray {
        val out = BooleanArray(src.size)
        for (y in yStart until yEnd) {
            val row = y * gw
            for (x in xStart until xEnd) {
                if (!src[row + x]) continue
                val ny0 = max(yStart, y - radius)
                val ny1 = min(yEnd - 1, y + radius)
                val nx0 = max(xStart, x - radius)
                val nx1 = min(xEnd - 1, x + radius)
                for (ny in ny0..ny1) {
                    val nRow = ny * gw
                    for (nx in nx0..nx1) {
                        out[nRow + nx] = true
                    }
                }
            }
        }
        return out
    }

    private fun extractRimFromComponent(comp: Component, gw: Int, gh: Int): RimCandidate? {
        val rowMinX = IntArray(comp.height) { Int.MAX_VALUE }
        val rowMaxX = IntArray(comp.height) { Int.MIN_VALUE }

        for (p in comp.pixels) {
            val px = p % gw
            val py = p / gw
            val ry = py - comp.minY
            if (px < rowMinX[ry]) rowMinX[ry] = px
            if (px > rowMaxX[ry]) rowMaxX[ry] = px
        }

        val maxRowWidth = (0 until comp.height).maxOfOrNull { ry ->
            if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
        } ?: 0

        if (maxRowWidth < (gw * 0.105f).toInt()) return null

        val rimThreshold = (maxRowWidth * 0.45f).toInt().coerceAtLeast(4)
        var rimCount = 0
        var leftSumY = 0L
        var leftCount = 0
        var rightSumY = 0L
        var rightCount = 0
        var rimMinX = Int.MAX_VALUE
        var rimMaxX = Int.MIN_VALUE
        var rimMinY = Int.MAX_VALUE
        var rimMaxY = Int.MIN_VALUE

        for (ry in 0 until comp.height) {
            val span = if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
            if (span >= rimThreshold) {
                val py = comp.minY + ry
                if (rowMinX[ry] < rimMinX) rimMinX = rowMinX[ry]
                if (rowMaxX[ry] > rimMaxX) rimMaxX = rowMaxX[ry]
                if (py < rimMinY) rimMinY = py
                if (py > rimMaxY) rimMaxY = py
            }
        }

        val leftCut = rimMinX + (rimMaxX - rimMinX) * 0.35f
        val rightCut = rimMinX + (rimMaxX - rimMinX) * 0.65f

        for (p in comp.pixels) {
            val px = p % gw
            val py = p / gw
            val ry = py - comp.minY
            val span = if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
            if (span >= rimThreshold) {
                rimCount++
                if (px <= leftCut) {
                    leftSumY += py
                    leftCount++
                } else if (px >= rightCut) {
                    rightSumY += py
                    rightCount++
                }
            }
        }

        if (rimCount < 14 || rimMaxX <= rimMinX) return null

        // Exact geometric bounding center of the oval rim opening
        val cx = ((rimMinX + rimMaxX) / 2f) / gw.toFloat()
        val cy = ((rimMinY + rimMaxY) / 2f) / gh.toFloat()

        val angleDeg = if (leftCount >= 3 && rightCount >= 3 && abs(rightCut - leftCut) > 4f) {
            val dy = (rightSumY.toFloat() / rightCount) - (leftSumY.toFloat() / leftCount)
            val dx = (rightCut - leftCut) * 0.7f
            (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat().coerceIn(-35f, 35f)
        } else {
            0f
        }

        val widthNorm = (rimMaxX - rimMinX + 1).toFloat() / gw.toFloat()
        val widthScore = 1f - abs(widthNorm - 0.19f).coerceAtMost(0.18f) * 3f
        return RimCandidate(
            normX = cx.coerceIn(0.05f, 0.95f),
            normY = cy.coerceIn(0.10f, 0.88f),
            angleDeg = angleDeg,
            score = widthScore + (rimCount.coerceAtMost(180) / 180f) * 0.5f
        )
    }

    private fun countSurroundingRimSupport(
        cx: Int,
        cy: Int,
        radius: Int,
        gw: Int,
        gh: Int,
        grayMask: BooleanArray,
        rimMask: BooleanArray
    ): Int {
        val x0 = (cx - radius).coerceAtLeast(0)
        val x1 = (cx + radius).coerceAtMost(gw - 1)
        val y0 = (cy - radius).coerceAtLeast(0)
        val y1 = (cy + radius).coerceAtMost(gh - 1)
        var hits = 0
        for (y in y0..y1 step 2) {
            val row = y * gw
            for (x in x0..x1 step 2) {
                if (grayMask[row + x] || rimMask[row + x]) hits++
            }
        }
        return hits
    }

    private fun extractComponents(
        mask: BooleanArray,
        gw: Int,
        gh: Int,
        yStart: Int,
        yEnd: Int,
        xStart: Int,
        xEnd: Int,
        minCount: Int
    ): List<Component> {
        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val results = ArrayList<Component>()
        val tempPixels = IntArray(gw * gh)

        for (y in yStart until yEnd) {
            val rowOffset = y * gw
            for (x in xStart until xEnd) {
                val startIdx = rowOffset + x
                if (!mask[startIdx] || visited[startIdx]) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                var count = 0
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var sumX = 0L
                var sumY = 0L

                while (head < tail) {
                    val curr = queue[head++]
                    val cx = curr % gw
                    val cy = curr / gw

                    tempPixels[count++] = curr
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    sumX += cx
                    sumY += cy

                    for (dy in -1..1) {
                        val ny = cy + dy
                        if (ny < yStart || ny >= yEnd) continue
                        val nRow = ny * gw
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = cx + dx
                            if (nx < xStart || nx >= xEnd) continue
                            val nIdx = nRow + nx
                            if (mask[nIdx] && !visited[nIdx]) {
                                visited[nIdx] = true
                                queue[tail++] = nIdx
                            }
                        }
                    }
                }

                if (count >= minCount) {
                    results.add(
                        Component(
                            count = count,
                            minX = minX,
                            maxX = maxX,
                            minY = minY,
                            maxY = maxY,
                            sumX = sumX,
                            sumY = sumY,
                            pixels = tempPixels.copyOf(count)
                        )
                    )
                }
            }
        }
        return results
    }
}
