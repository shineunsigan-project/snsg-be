package com.shineunsigan.snsg.user.domain.model;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

import com.shineunsigan.snsg.common.exception.BusinessException;
import com.shineunsigan.snsg.user.domain.exception.UserErrorCode;

/**
 * PNG에서 크기·픽셀 데이터·색 재현에 필요한 청크만 남기고 나머지를 바이트 단위로 지운다(무손실).
 * <p>
 * 지울 것을 고르지 않고 남길 것을 고른다. 남기는 것은 IHDR, PLTE, tRNS, cHRM, gAMA, iCCP, sBIT, sRGB, pHYs, IDAT, IEND다.
 * eXIf(위치)·tEXt·iTXt·zTXt·tIME·사설 청크·APNG 청크는 지우고, IEND 뒤의 바이트는 버린다.
 * 남긴 청크는 길이·타입·데이터·CRC를 원본 그대로 옮긴다. 구조가 깨진 파일은 {@link UserErrorCode#INVALID_PROFILE_IMAGE}다.
 */
final class PngMetadataStripper {

    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final String IHDR = "IHDR";
    private static final String IEND = "IEND";
    private static final Set<String> KEPT_CHUNKS = Set.of(
            IHDR, "PLTE", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "pHYs", "IDAT", IEND);

    /** 길이(4) + 타입(4) + CRC(4). */
    private static final int CHUNK_OVERHEAD = 12;

    private PngMetadataStripper() {
    }

    static byte[] strip(byte[] content) {
        if (content.length < SIGNATURE.length
                || !Arrays.equals(content, 0, SIGNATURE.length, SIGNATURE, 0, SIGNATURE.length)) {
            throw invalid();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length);
        out.write(content, 0, SIGNATURE.length);
        int position = SIGNATURE.length;
        boolean first = true;
        while (true) {
            if (position + CHUNK_OVERHEAD > content.length) {
                throw invalid();
            }
            long dataLength = readUnsignedInt(content, position);
            long end = position + CHUNK_OVERHEAD + dataLength;
            if (end > content.length) {
                throw invalid();
            }
            String type = new String(content, position + 4, 4, StandardCharsets.ISO_8859_1);
            if (first && !IHDR.equals(type)) {
                throw invalid();
            }
            first = false;
            if (KEPT_CHUNKS.contains(type)) {
                out.write(content, position, (int) (end - position));
            }
            if (IEND.equals(type)) {
                return out.toByteArray();
            }
            position = (int) end;
        }
    }

    private static long readUnsignedInt(byte[] content, int at) {
        return ((long) (content[at] & 0xFF) << 24)
                | ((content[at + 1] & 0xFF) << 16)
                | ((content[at + 2] & 0xFF) << 8)
                | (content[at + 3] & 0xFF);
    }

    private static BusinessException invalid() {
        return new BusinessException(UserErrorCode.INVALID_PROFILE_IMAGE);
    }
}
