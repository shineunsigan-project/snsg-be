package com.shineunsigan.snsg.user.domain.model;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import com.shineunsigan.snsg.common.exception.BusinessException;
import com.shineunsigan.snsg.user.domain.exception.UserErrorCode;

/**
 * JPEG에서 디코딩에 필요한 마커와 허용한 APPn만 남기고 나머지를 바이트 단위로 지운다(무손실).
 * <p>
 * 지울 것을 고르지 않고 남길 것을 고른다. 남기는 것은 SOI, SOFn(0xC0~0xCF 중 0xC4·0xC8·0xCC 제외), DHT, DAC, DQT, DRI, DNL,
 * SOS와 그 뒤 압축 데이터(RSTn 포함), EOI, 그리고 APP0 JFIF, APP2 ICC_PROFILE(색 재현), APP14 Adobe(색 변환)다.
 * EXIF·XMP·MPF·IPTC 등 그 밖의 APPn, COM, JPGn·예약 마커 등 나머지는 모두 지운다.
 * 첫 EOI 뒤의 바이트(Ultra HDR·MPF의 보조 이미지)는 버린다.
 * <p>
 * 회전 정보는 원본 EXIF의 Orientation이 2~8일 때 그 값 하나만 든 최소 EXIF로 다시 넣는다. 브라우저가 이 값으로 사진을 세운다.
 * 원본 EXIF를 읽을 수 없으면 EXIF 없이 둔다. 구조가 깨진 파일은 {@link UserErrorCode#INVALID_PROFILE_IMAGE}다.
 */
final class JpegMetadataStripper {

    private static final int MARKER_PREFIX = 0xFF;
    private static final int SOI = 0xD8;
    private static final int EOI = 0xD9;
    private static final int SOS = 0xDA;
    private static final int RST0 = 0xD0;
    private static final int RST7 = 0xD7;
    private static final int SOF0 = 0xC0;
    private static final int SOF15 = 0xCF;
    private static final int JPG = 0xC8;
    private static final int DQT = 0xDB;
    private static final int DNL = 0xDC;
    private static final int DRI = 0xDD;
    private static final int APP0 = 0xE0;
    private static final int APP1 = 0xE1;
    private static final int APP2 = 0xE2;
    private static final int APP14 = 0xEE;

    private static final byte[] JFIF = ascii("JFIF\0");
    private static final byte[] ICC_PROFILE = ascii("ICC_PROFILE\0");
    private static final byte[] ADOBE = ascii("Adobe");
    private static final byte[] EXIF = ascii("Exif\0\0");

    private static final int ORIENTATION_TAG = 0x0112;
    private static final int SHORT_TYPE = 3;

    private final byte[] source;
    private final ByteArrayOutputStream out;
    private int position;
    private int exifInsertOffset = 2;
    private boolean exifSeen;
    private int orientation;
    private boolean scanSeen;

    private JpegMetadataStripper(byte[] source) {
        this.source = source;
        this.out = new ByteArrayOutputStream(source.length);
    }

    static byte[] strip(byte[] content) {
        return new JpegMetadataStripper(content).run();
    }

    private byte[] run() {
        readStartOfImage();
        while (true) {
            int marker = readMarker();
            if (marker == EOI) {
                writeMarker(EOI);
                break;
            }
            copySegment(marker);
        }
        if (!scanSeen) {
            throw invalid();
        }
        return withOrientation(out.toByteArray());
    }

    private void readStartOfImage() {
        if (source.length < 2 || (source[0] & 0xFF) != MARKER_PREFIX || (source[1] & 0xFF) != SOI) {
            throw invalid();
        }
        writeMarker(SOI);
        position = 2;
    }

    /** 마커 자리의 {@code FF}와 채움 {@code FF}를 건너뛰고 마커 코드를 읽는다. */
    private int readMarker() {
        if (position >= source.length || (source[position] & 0xFF) != MARKER_PREFIX) {
            throw invalid();
        }
        while (position < source.length && (source[position] & 0xFF) == MARKER_PREFIX) {
            position++;
        }
        if (position >= source.length) {
            throw invalid();
        }
        int marker = source[position++] & 0xFF;
        if (marker == 0x00 || marker == SOI) {
            throw invalid();
        }
        return marker;
    }

    private void copySegment(int marker) {
        if (isStandalone(marker)) {
            if (marker >= RST0 && marker <= RST7) {
                writeMarker(marker);
            }
            return;
        }
        int start = position;
        if (start + 2 > source.length) {
            throw invalid();
        }
        int length = ((source[start] & 0xFF) << 8) | (source[start + 1] & 0xFF);
        int end = start + length;
        if (length < 2 || end > source.length) {
            throw invalid();
        }
        position = end;
        if (marker == APP1) {
            readOrientationOnce(start + 2, end);
        }
        if (isKept(marker, start + 2, end)) {
            writeMarker(marker);
            out.write(source, start, length);
            if (marker == APP0 && exifInsertOffset == 2 && startsWith(start + 2, end, JFIF)) {
                exifInsertOffset = out.size();
            }
        }
        if (marker == SOS) {
            scanSeen = true;
            copyEntropyCodedData();
        }
    }

    /** 길이 없이 마커만 있는 것: TEM(0x01)과 RSTn. RSTn만 남기고 TEM은 지운다. */
    private boolean isStandalone(int marker) {
        return marker == 0x01 || (marker >= RST0 && marker <= RST7);
    }

    private boolean isKept(int marker, int payloadStart, int end) {
        if (marker >= SOF0 && marker <= SOF15 && marker != JPG) {
            return true; // SOFn과 DHT(0xC4)·DAC(0xCC)
        }
        if (marker == DQT || marker == DRI || marker == DNL || marker == SOS) {
            return true;
        }
        return (marker == APP0 && startsWith(payloadStart, end, JFIF))
                || (marker == APP2 && startsWith(payloadStart, end, ICC_PROFILE))
                || (marker == APP14 && startsWith(payloadStart, end, ADOBE));
    }

    /** SOS 뒤 압축 데이터를 다음 마커 앞까지 옮긴다. {@code FF 00}(스터핑)과 RSTn은 데이터다. */
    private void copyEntropyCodedData() {
        int start = position;
        while (true) {
            if (position >= source.length) {
                throw invalid();
            }
            if ((source[position] & 0xFF) != MARKER_PREFIX) {
                position++;
                continue;
            }
            if (position + 1 >= source.length) {
                throw invalid();
            }
            int next = source[position + 1] & 0xFF;
            if (next == 0x00 || (next >= RST0 && next <= RST7)) {
                position += 2;
                continue;
            }
            break;
        }
        out.write(source, start, position - start);
    }

    /** 첫 EXIF APP1에서만 Orientation을 읽는다. 읽을 수 없으면 회전 정보 없이 둔다. */
    private void readOrientationOnce(int payloadStart, int end) {
        if (exifSeen || !startsWith(payloadStart, end, EXIF)) {
            return;
        }
        exifSeen = true;
        int value = readOrientation(payloadStart + EXIF.length, end);
        if (value >= 2 && value <= 8) {
            orientation = value;
        }
    }

    private int readOrientation(int tiffStart, int end) {
        if (tiffStart + 8 > end) {
            return 0;
        }
        boolean bigEndian;
        if (source[tiffStart] == 'M' && source[tiffStart + 1] == 'M') {
            bigEndian = true;
        } else if (source[tiffStart] == 'I' && source[tiffStart + 1] == 'I') {
            bigEndian = false;
        } else {
            return 0;
        }
        if (readShort(tiffStart + 2, bigEndian) != 42) {
            return 0;
        }
        long ifdOffset = readInt(tiffStart + 4, bigEndian);
        long ifdStart = tiffStart + ifdOffset;
        if (ifdOffset < 8 || ifdStart + 2 > end) {
            return 0;
        }
        int count = readShort((int) ifdStart, bigEndian);
        for (int i = 0; i < count; i++) {
            long entry = ifdStart + 2 + 12L * i;
            if (entry + 12 > end) {
                return 0;
            }
            int at = (int) entry;
            if (readShort(at, bigEndian) == ORIENTATION_TAG) {
                if (readShort(at + 2, bigEndian) != SHORT_TYPE || readInt(at + 4, bigEndian) != 1) {
                    return 0;
                }
                return readShort(at + 8, bigEndian);
            }
        }
        return 0;
    }

    /** Orientation 하나만 든 최소 EXIF APP1을 APP0 JFIF 뒤(없으면 SOI 뒤)에 넣는다. */
    private byte[] withOrientation(byte[] stripped) {
        if (orientation == 0) {
            return stripped;
        }
        byte[] exif = {
                (byte) 0xFF, (byte) APP1, 0x00, 0x22,
                'E', 'x', 'i', 'f', 0x00, 0x00,
                'M', 'M', 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
                0x00, 0x01,
                0x01, 0x12, 0x00, SHORT_TYPE, 0x00, 0x00, 0x00, 0x01, 0x00, (byte) orientation, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00};
        byte[] result = new byte[stripped.length + exif.length];
        System.arraycopy(stripped, 0, result, 0, exifInsertOffset);
        System.arraycopy(exif, 0, result, exifInsertOffset, exif.length);
        System.arraycopy(stripped, exifInsertOffset, result, exifInsertOffset + exif.length,
                stripped.length - exifInsertOffset);
        return result;
    }

    private void writeMarker(int marker) {
        out.write(MARKER_PREFIX);
        out.write(marker);
    }

    private boolean startsWith(int from, int end, byte[] prefix) {
        return end - from >= prefix.length
                && Arrays.equals(source, from, from + prefix.length, prefix, 0, prefix.length);
    }

    private int readShort(int at, boolean bigEndian) {
        int a = source[at] & 0xFF;
        int b = source[at + 1] & 0xFF;
        return bigEndian ? (a << 8) | b : (b << 8) | a;
    }

    private long readInt(int at, boolean bigEndian) {
        long value = 0;
        for (int i = 0; i < 4; i++) {
            int index = bigEndian ? at + i : at + 3 - i;
            value = (value << 8) | (source[index] & 0xFF);
        }
        return value;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static BusinessException invalid() {
        return new BusinessException(UserErrorCode.INVALID_PROFILE_IMAGE);
    }
}
