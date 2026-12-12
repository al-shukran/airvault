package app.lensly.core.ur

import app.lensly.core.parse.ParserLimits
import com.sparrowwallet.hummingbird.Bytewords
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder
import com.sparrowwallet.hummingbird.fountain.FountainEncoder
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

class UrScannerTest {

    private val pubkey = Numeric.hexStringToByteArray("02eae4b876a8696134b868f88cc2f51f715f2dbedb7446b8e6edf3d4541c4eb67b")
    private val chainCode = Numeric.hexStringToByteArray("d882718b7a42806803eeb17f7483f20620611adb88fc943c898dc5aba94c2819")

    @Test
    fun rejectsTextThatIsNotUr() {
        val scanner = UrScanner()
        assertFalse(scanner.receive("hello"))
        assertNull(scanner.result())
        assertEquals(0.0, scanner.progress, 0.0)
    }

    @Test
    fun acceptsSingleFrameInEitherCase() {
        val upper = KeystoneVectors.ur("eth-signature.txt").uppercase()
        val scanner = UrScanner()
        assertTrue(scanner.receive(upper))
        assertNotNull(scanner.result())
        assertEquals(1.0, scanner.progress, 0.0)
    }

    @Test
    fun ignoresFramesOnceAUrIsComplete() {
        val scanner = UrScanner()
        assertTrue(scanner.receive(KeystoneVectors.ur("eth-signature.txt")))
        val first = scanner.result()
        assertFalse(scanner.receive(KeystoneVectors.ur("eth-sign-request-origin.txt")))
        assertSame(first, scanner.result())
    }

    @Test
    fun progressRisesToOneAcrossAnimatedFrames() {
        val frames = CryptoHdKeyEncoder.urParts(pubkey, chainCode, 0x12345678, 0x0badf00d, "Lensly", maxFragment = 40)
        val scanner = UrScanner()
        var last = 0.0
        for (frame in frames.take(200)) {
            assertTrue(scanner.receive(frame))
            assertTrue(scanner.progress >= last, "progress fell from $last to ${scanner.progress}")
            last = scanner.progress
            if (scanner.result() != null) break
        }
        assertNotNull(scanner.result())
        assertEquals(1.0, scanner.progress, 0.0)
    }

    @Test
    fun refusesAPartThatDeclaresMoreThanTheLimitOfParts() {
        val declared = "ur:eth-sign-request/1-${ParserLimits.MAX_UR_PARTS + 1}/aa"
        assertEquals("The request has more than ${ParserLimits.MAX_UR_PARTS} parts.", urPartRefusal(declared))
        assertFalse(UrScanner().receive(declared))
    }

    @Test
    fun aTrailingOrDoubleSlashCannotSkipTheLimitOfParts() {
        // Ten bytes per fragment over 5,120 fragments gives a real frame that declares 5,120 parts, far above the limit.
        val parts = ParserLimits.MAX_UR_PARTS * 5
        val frame = framesOf(UR("eth-sign-request", ByteArray(parts * 10)), maxFragment = 10).first().lowercase()
        assertTrue(frame.startsWith("ur:eth-sign-request/1-$parts/"), frame.take(40))
        assertFalse(UrScanner().receive(frame))
        for (variant in listOf("$frame/", "$frame//", frame.replaceFirst("/1-", "//1-"))) {
            assertFalse(UrScanner().receive(variant), variant.take(40))
        }
    }

    @Test
    fun aPartDeclaringAnAbsurdCountIsRefusedBeforeTheDecoderBuildsItsIndexes() {
        // The decoder keeps one index per declared part, so these must never reach it.
        for (absurd in listOf("ur:eth-sign-request/1-2147483647/aa", "ur:eth-sign-request/1-99999999999999999999/aa")) {
            assertNotNull(urPartRefusal(absurd), absurd)
            assertFalse(UrScanner().receive(absurd), absurd)
        }
    }

    @Test
    fun acceptsPartsAtTheCountLimitAndTheRealVectors() {
        assertNull(urPartRefusal("ur:eth-sign-request/1-${ParserLimits.MAX_UR_PARTS}/aa"))
        assertNull(urPartRefusal(KeystoneVectors.ur("eth-sign-request-origin.txt")))
    }

    @Test
    fun refusesAPartLongerThanTheCharacterLimit() {
        val long = "ur:eth-sign-request/1-2/" + "a".repeat(ParserLimits.MAX_UR_PART_CHARS)
        assertEquals("A code is longer than ${ParserLimits.MAX_UR_PART_CHARS} characters.", urPartRefusal(long))
        assertFalse(UrScanner().receive(long))
    }

    @Test
    fun refusesAFrameWhoseIndexOrCountIsZero() {
        // No encoder numbers a frame 0: frames count from 1. The decoder would file frame 0 as fragment -1, which no set of real
        // fragments matches, so a scan holding it could never complete.
        val cbor = FountainEncoder.Part(0, 2, 20, 1L, ByteArray(10)).toCborBytes()
        val zero = "ur:bytes/0-2/" + Bytewords.encode(cbor, Bytewords.Style.MINIMAL)
        assertEquals("The code is not a valid UR part.", urPartRefusal(zero))
        assertFalse(UrScanner().receive(zero))
        assertEquals("The code is not a valid UR part.", urPartRefusal("ur:bytes/1-0/aa"))
    }

    @Test
    fun aFountainStreamJoinedLateStillDecodes() {
        // In BC-UR, frames past the declared count are fountain parts that mix several fragments. They are legal and a scan that
        // starts late, or misses frames, needs them.
        val ur = UR("bytes", ByteArray(640) { it.toByte() })
        val frames = framesOf(ur, maxFragment = 10).iterator()
        val declared = UrScanner().apply { receive(frames.next()) }.expectedParts
        repeat(3 * declared) { frames.next() }
        val scanner = UrScanner()
        var sent = 0
        while (scanner.result() == null && sent < 10 * declared) {
            val frame = frames.next()
            frames.next() // the camera misses every other frame
            assertTrue(scanner.receive(frame))
            sent++
        }
        assertFalse(scanner.failed)
        assertContentEquals(ur.cborBytes, scanner.result()?.cborBytes)
    }

    @Test
    fun aStreamThatCannotCompleteIsCutOffAfterABoundedNumberOfDistinctParts() {
        // Every frame that mixes in fragment 0 is left out, so the decoder can never finish. Without a bound the scanner would take
        // such frames, and the decoder keep them, for as long as the animation runs.
        val frames = framesOf(UR("bytes", ByteArray(640) { it.toByte() }), maxFragment = 10)
            .filter { 0 !in URDecoder().apply { receivePart(it) }.lastPartIndexes }
            .iterator()
        val scanner = UrScanner(steppingClock(500_000L))
        var taken = 0
        while (taken < 10_000 && scanner.receive(frames.next())) {
            taken++
            assertNull(scanner.result())
        }
        // The bound is 4 x declared + 64, stated here as numbers so a change to it fails this test.
        assertEquals(64, scanner.expectedParts)
        assertEquals(320, taken)
        assertEquals(4_160, maxScanParts(ParserLimits.MAX_UR_PARTS))
        assertTrue(scanner.failed)
        assertFalse(scanner.receive(frames.next()))
    }

    @Test
    fun repeatedFramesOfALoopingAnimationDoNotUseUpTheBound() {
        // A loop of the declared frames with frame 1 missing repeats the same parts, which count once.
        val loop = framesOf(UR("bytes", ByteArray(640) { it.toByte() }), maxFragment = 10).let(::firstDeclaredFrames).drop(1)
        val scanner = UrScanner(steppingClock(500_000L))
        repeat(50) { loop.forEach { assertTrue(scanner.receive(it)) } }
        assertFalse(scanner.failed)
        assertNull(scanner.result())
    }

    @Test
    fun aSingleFrameCodeCannotReplaceAnAnimatedScanInProgress() {
        val ur = UR("bytes", ByteArray(640) { it.toByte() })
        val frames = firstDeclaredFrames(framesOf(ur, maxFragment = 10))
        val single = framesOf(UR("bytes", ByteArray(5) { 7 }), maxFragment = 10).first()
        val scanner = UrScanner()
        assertTrue(scanner.receive(frames.first()))
        assertFalse(scanner.receive(single))
        assertNull(scanner.result())
        frames.drop(1).forEach { assertTrue(scanner.receive(it)) }
        assertContentEquals(ur.cborBytes, scanner.result()?.cborBytes)
        // On its own, the same single-frame code is read as usual.
        assertNotNull(UrScanner().apply { assertTrue(receive(single)) }.result())
    }

    /** The frames numbered 1 to the declared count, which carry each fragment once. */
    private fun firstDeclaredFrames(frames: Sequence<String>): List<String> {
        val declared = UrScanner().apply { receive(frames.first()) }.expectedParts
        return frames.take(declared).toList()
    }

    @Test
    fun aScanPastItsDecodeBudgetIsRefusedWithTheFrameThatRunsOver() {
        // Each frame reads the clock twice, so with a 5 s step every frame costs 5 s of decode time: the second frame ends at
        // exactly 10 s, which is not past the budget, and the third one passes it.
        var now = 0L
        val scanner = UrScanner { now += 5_000_000_000L; now }
        val frames = firstDeclaredFrames(framesOf(UR("bytes", ByteArray(640) { it.toByte() }), maxFragment = 10))
        assertTrue(scanner.receive(frames[0]))
        assertTrue(scanner.receive(frames[1]))
        assertFalse(scanner.failed)
        assertTrue(scanner.receive(frames[2]), "the frame that passes the budget is reported")
        assertTrue(scanner.failed)
        assertNull(scanner.result())
        assertFalse(scanner.receive(frames[3]))
    }

    @Test
    fun aFrameTheDecoderRefusesIsReportedWhenItTakesTheScanPastItsBudget() {
        // Lumio's scans read a false receive as a code that is not part of the scan, so the frame that runs the budget out is
        // reported as the refusal even when the decoder refuses that frame.
        var now = 0L
        val scanner = UrScanner { now += 5_000_000_000L; now }
        val frames = firstDeclaredFrames(framesOf(UR("bytes", ByteArray(640) { it.toByte() }), maxFragment = 10))
        val foreign = firstDeclaredFrames(framesOf(UR("bytes", ByteArray(640) { (it + 1).toByte() }), maxFragment = 10))[2]
        assertFalse(UrScanner().apply { assertTrue(receive(frames[0])) }.receive(foreign), "the decoder refuses the other code's frame")
        assertTrue(scanner.receive(frames[0]))
        assertTrue(scanner.receive(frames[1]))
        assertFalse(scanner.failed)
        assertTrue(scanner.receive(foreign), "the refused frame that passes the budget is reported")
        assertTrue(scanner.failed)
        assertNull(scanner.result())
    }

    @Test
    fun theLargestLegitimateAnimatedUrStillDecodesWithinTheBudget() {
        // The most parts a UR may declare, of 69 bytes each, is the largest legitimate animation: MAX_UR_PARTS parts.
        // The CBOR header of a byte string takes a few bytes, so the payload is 16 bytes short of the full size.
        val ur = UR("bytes", ByteArray(ParserLimits.MAX_UR_PARTS * 69 - 16) { (it * 31).toByte() })
        val frames = framesOf(ur, maxFragment = 69).iterator()
        val first = frames.next()
        // Each decoder call costs 0.5 ms on this clock, so the largest animation stays far inside the budget on any runner.
        val scanner = UrScanner(steppingClock(500_000L))
        assertTrue(scanner.receive(first))
        assertEquals(ParserLimits.MAX_UR_PARTS, scanner.expectedParts)
        var sent = 1
        while (scanner.result() == null && sent < 4 * ParserLimits.MAX_UR_PARTS) {
            assertTrue(scanner.receive(frames.next()))
            sent++
        }
        assertFalse(scanner.failed)
        assertContentEquals(ur.cborBytes, scanner.result()?.cborBytes)
    }

    @Test
    fun theBudgetIsExactlyTenSecondsOfDecoderTime() {
        // The clock is read before and after each decoder call. The second frame takes exactly 10 s, which is not past the budget;
        // the third takes one nanosecond more, which is.
        val reads = listOf(0L, 0L, 0L, 10_000_000_000L, 10_000_000_000L, 10_000_000_001L).iterator()
        val scanner = UrScanner { reads.next() }
        val frames = firstDeclaredFrames(framesOf(UR("bytes", ByteArray(640) { it.toByte() }), maxFragment = 10))
        assertTrue(scanner.receive(frames[0]))
        assertTrue(scanner.receive(frames[1]))
        assertFalse(scanner.failed, "10 s of decoder time is within the budget")
        assertTrue(scanner.receive(frames[2]), "the frame that passes the budget by 1 ns is reported")
        assertTrue(scanner.failed)
    }

    /** A clock that moves [stepNs] on each read, so each decoder call costs exactly [stepNs], whatever the speed of the runner. */
    private fun steppingClock(stepNs: Long): () -> Long {
        var now = 0L
        return { now += stepNs; now }
    }

    @Test
    fun leavesTextThatIsNotAUrPartToTheDecoder() {
        assertNull(urPartRefusal("https://example.com/" + "a".repeat(5000)))
        assertFalse(UrScanner().receive("https://example.com/" + "a".repeat(5000)))
    }
}
