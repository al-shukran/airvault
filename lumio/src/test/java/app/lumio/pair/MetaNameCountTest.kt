package app.lumio.pair

import org.junit.Assert.assertThrows
import org.junit.Test

/** The META record stores each chain's name count in one byte, so a count above 255 is refused rather than wrapped (#2216). */
class MetaNameCountTest {

    @Test
    fun aChainWithMoreThan255NamesIsRefusedNotWrapped() {
        val meta = PairRecords.Meta(1L, 0L, "w", "w", 0, List(256) { null }, emptyList(), emptyList())

        assertThrows(IllegalArgumentException::class.java) { PairRecords.encodeMeta(meta) }
    }

    @Test
    fun aChainWith255NamesStillEncodes() {
        val meta = PairRecords.Meta(1L, 0L, "w", "w", 0, List(255) { null }, emptyList(), emptyList())

        PairRecords.encodeMeta(meta)
    }
}
