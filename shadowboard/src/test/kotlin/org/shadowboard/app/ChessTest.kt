package org.shadowboard.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.shadowboard.app.chess.Chess

class ChessTest {
    private fun perft(fen: String, vararg expected: Long) {
        val c = Chess(fen)
        expected.forEachIndexed { i, n -> assertEquals("$fen depth ${i + 1}", n, c.perft(i + 1)) }
    }

    @Test
    fun startPosition() = perft(Chess.START, 20, 400, 8_902, 197_281)

    @Test
    fun kiwipete() = perft("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", 48, 2_039, 97_862)

    @Test
    fun endgameWithEnPassantPins() = perft("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 14, 191, 2_812, 43_238)

    @Test
    fun promotionsAndCastlingRights() = perft("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", 6, 264, 9_467)

    @Test
    fun discoveredChecks() = perft("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", 44, 1_486, 62_379)

    @Test
    fun scholarsMateAndSan() {
        val c = Chess()
        for (m in listOf("e2e4", "e7e5", "f1c4", "b8c6", "d1h5", "g8f6", "h5f7")) assertTrue(c.play(m))
        assertEquals("1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 4. Qxf7#", c.moveText())
        val outcome = c.outcome()
        assertNotNull(outcome)
        assertEquals("1-0", outcome!!.result)
        assertFalse(c.play("a7a6"))
    }

    @Test
    fun pgnRoundTrip() {
        val c = Chess.parse("[Event \"Test\"]\n\n1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6 dxc6 5. O-O f6 *")
        assertEquals(10, c.ply)
        assertEquals(c.fen(), Chess.parse(c.moveText()).fen())
        assertNull(c.outcome())
    }

    @Test
    fun rejectsInvalidPositions() {
        for (bad in listOf(
            "8/8/8/8/8/8/8/8 w - - 0 1",
            "4k3/8/8/8/8/8/8/4K2R w KQ - 0 1",
            "P3k3/8/8/8/8/8/8/4K3 w - - 0 1",
            "4k3/8/8/8/8/8/8/4K3 w - e3 0 1",
            "4k3/8/8/8/8/8/4q3/4K3 b - - 0 1",
        )) {
            try {
                Chess.fromFen(bad)
                fail("Accepted $bad")
            } catch (e: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun drawRules() {
        assertEquals("Insufficient material", Chess("4k3/8/8/8/8/8/8/4KB2 w - - 0 1").outcome()?.reason)
        assertEquals("Stalemate", Chess("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").outcome()?.reason)
        val c = Chess()
        repeat(2) { for (m in listOf("g1f3", "g8f6", "f3g1", "f6g8")) assertTrue(c.play(m)) }
        assertTrue(c.drawClaimable)
    }

    @Test
    fun engineFindsMateInOne() {
        val c = Chess("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1")
        assertEquals("a1a8", c.bestMove(2))
    }
}
