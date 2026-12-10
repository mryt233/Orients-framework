// 作者：mryt233
package cn.blockforge.orient.framework.pure;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BoundedUtf8Test {
    private static class Tracked extends ByteArrayInputStream {
        boolean closed;
        Tracked(byte[] bytes) { super(bytes); }
        @Override public void close() { closed = true; }
    }

    @Test void strictMultibyteAtExactLimitAndShortStream() throws IOException {
        byte[] bytes = "台🍜".getBytes(StandardCharsets.UTF_8);
        assertEquals(7, bytes.length);
        assertEquals(new BoundedUtf8.Decoded("台🍜", 7), BoundedUtf8.read(new Tracked(bytes), 7, 20));
        assertEquals(new BoundedUtf8.Decoded("台🍜", 7), BoundedUtf8.read(new Tracked(bytes), 20, 7));
        var input = new Tracked(bytes);
        assertEquals(new BoundedUtf8.Decoded("台🍜", 7), BoundedUtf8.read(input, Integer.MAX_VALUE, Long.MAX_VALUE));
        assertFalse(input.closed);
    }

    @Test void oversizeConsumesOnlyOneExtraByteAndDoesNotClose() {
        for (int entry : new int[]{3, 10}) {
            var input = new Tracked(new byte[10]);
            assertThrows(IOException.class, () -> BoundedUtf8.read(input, entry, 3));
            assertEquals(6, input.available());
            assertFalse(input.closed);
        }
    }

    @Test void zeroBudgetAllowsOnlyEofAndNegativeParametersDoNotConsume() throws IOException {
        assertEquals(new BoundedUtf8.Decoded("", 0), BoundedUtf8.read(new Tracked(new byte[0]), 10, 0));
        var input = new Tracked(new byte[1]);
        assertThrows(IllegalArgumentException.class, () -> BoundedUtf8.read(input, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> BoundedUtf8.read(input, 10, -1));
        assertEquals(1, input.available());
        assertThrows(IOException.class, () -> BoundedUtf8.read(input, 0, 10));
    }

    @Test void malformedAndTruncatedCodePointsAreNotReplaced() {
        for (byte[] bytes : new byte[][]{{(byte) 0xc0, (byte) 0xaf}, {(byte) 0xe4, (byte) 0xb8}}) {
            var input = new Tracked(bytes);
            assertThrows(CharacterCodingException.class, () -> BoundedUtf8.read(input, 20, 20));
            assertFalse(input.closed);
        }
    }

    @Test void zeroLengthBulkReadMakesProgressAndReadErrorRemainsOriginal() throws IOException {
        var odd = new Tracked(new byte[]{'a', 'b'}) {
            @Override public synchronized int read(byte[] bytes, int off, int count) { return 0; }
        };
        assertEquals(new BoundedUtf8.Decoded("ab", 2), BoundedUtf8.read(odd, 3, 3));
        var failure = new IOException("read failed");
        var failed = new InputStream() {
            @Override public int read() throws IOException { throw failure; }
            @Override public void close() { fail("caller owns the stream"); }
        };
        assertSame(failure, assertThrows(IOException.class, () -> BoundedUtf8.read(failed, 0, 0)));
    }
}
