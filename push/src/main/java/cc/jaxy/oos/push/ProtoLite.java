package cc.jaxy.oos.push;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Zero-dependency protobuf wire encoder/decoder used by both Google Checkin
 * and MCS (Mobile Connection Server) v41 push protocol.
 */
final class ProtoLite {
    static final int WIRE_VARINT = 0;
    static final int WIRE_FIXED64 = 1;
    static final int WIRE_DELIMITED = 2;
    static final int WIRE_FIXED32 = 5;

    private ProtoLite() {}

    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream(128);

        void writeVarintField(int fieldNum, long value) {
            writeTag(fieldNum, WIRE_VARINT);
            writeRawVarint(value);
        }

        void writeBoolField(int fieldNum, boolean value) {
            writeVarintField(fieldNum, value ? 1L : 0L);
        }

        void writeFixed64Field(int fieldNum, long value) {
            writeTag(fieldNum, WIRE_FIXED64);
            for (int i = 0; i < 8; i++) {
                out.write((int) ((value >>> (i * 8)) & 0xffL));
            }
        }

        void writeFixed32Field(int fieldNum, int value) {
            writeTag(fieldNum, WIRE_FIXED32);
            for (int i = 0; i < 4; i++) {
                out.write((value >>> (i * 8)) & 0xff);
            }
        }

        void writeStringField(int fieldNum, String value) {
            if (value == null) return;
            writeBytesField(fieldNum, value.getBytes(StandardCharsets.UTF_8));
        }

        void writeBytesField(int fieldNum, byte[] value) {
            if (value == null) return;
            writeTag(fieldNum, WIRE_DELIMITED);
            writeRawVarint(value.length);
            out.write(value, 0, value.length);
        }

        private void writeTag(int fieldNum, int wireType) {
            writeRawVarint(((long) fieldNum << 3) | (wireType & 0x7));
        }

        void writeRawVarint(long v) {
            long u = v;
            while ((u & ~0x7fL) != 0) {
                out.write((int) ((u & 0x7fL) | 0x80L));
                u >>>= 7;
            }
            out.write((int) (u & 0x7fL));
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }
    }

    static final class Reader {
        private final byte[] buf;
        private int pos;
        private final int end;

        Reader(byte[] buf) {
            this(buf, 0, buf.length);
        }

        Reader(byte[] buf, int off, int len) {
            this.buf = buf;
            this.pos = off;
            this.end = Math.min(buf.length, off + len);
        }

        boolean hasMore() {
            return pos < end;
        }

        int readTag() {
            return (int) readVarint();
        }

        long readVarint() {
            long result = 0;
            int shift = 0;
            while (pos < end && shift < 64) {
                int b = buf[pos++] & 0xff;
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
            return result;
        }

        long readFixed64() {
            if (pos + 8 > end) {
                pos = end;
                return 0L;
            }
            long v = 0;
            for (int i = 0; i < 8; i++) {
                v |= ((long) (buf[pos + i] & 0xff)) << (i * 8);
            }
            pos += 8;
            return v;
        }

        int readFixed32() {
            if (pos + 4 > end) {
                pos = end;
                return 0;
            }
            int v = (buf[pos] & 0xff)
                    | ((buf[pos + 1] & 0xff) << 8)
                    | ((buf[pos + 2] & 0xff) << 16)
                    | ((buf[pos + 3] & 0xff) << 24);
            pos += 4;
            return v;
        }

        byte[] readBytes() {
            int len = (int) readVarint();
            if (len < 0 || pos + len > end) {
                pos = end;
                return new byte[0];
            }
            byte[] out = new byte[len];
            System.arraycopy(buf, pos, out, 0, len);
            pos += len;
            return out;
        }

        String readString() {
            return new String(readBytes(), StandardCharsets.UTF_8);
        }

        void skipField(int wireType) {
            switch (wireType) {
                case WIRE_VARINT:
                    readVarint();
                    break;
                case WIRE_FIXED64:
                    pos = Math.min(end, pos + 8);
                    break;
                case WIRE_DELIMITED: {
                    int len = (int) readVarint();
                    pos = (len < 0 || pos + len > end) ? end : pos + len;
                    break;
                }
                case WIRE_FIXED32:
                    pos = Math.min(end, pos + 4);
                    break;
                default:
                    pos = end;
                    break;
            }
        }
    }

    static byte[] encodeVarint32(int value) {
        Writer w = new Writer();
        w.writeRawVarint(value & 0xffffffffL);
        return w.toByteArray();
    }

    static int readStreamVarint(InputStream in) throws IOException {
        int result = 0;
        int shift = 0;
        while (shift < 35) {
            int b = in.read();
            if (b < 0) return -1;
            result |= (b & 0x7f) << shift;
            if ((b & 0x80) == 0) return result;
            shift += 7;
        }
        throw new IOException("Malformed varint");
    }

    static boolean readFully(InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }
}
