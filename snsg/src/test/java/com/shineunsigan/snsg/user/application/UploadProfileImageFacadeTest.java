package com.shineunsigan.snsg.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.shineunsigan.snsg.common.exception.BusinessException;
import com.shineunsigan.snsg.user.application.port.out.FileStoragePort;
import com.shineunsigan.snsg.user.domain.exception.UserErrorCode;

/**
 * 픽스처는 {@code src/test/resources/profile-image/}에 있다. 좌표는 서울시청(37°33'59.4"N, 126°58'40.8"E)이다.
 * <ul>
 *   <li>{@code gps-exif-big-endian.jpg}: EXIF(MM, Orientation 6, Make/Model, GPS IFD), XMP, COM, EOI 뒤 EXIF GPS가 든 두 번째 JPEG</li>
 *   <li>{@code gps-exif-little-endian.jpg}: EXIF(II, Orientation 8, GPS IFD)</li>
 *   <li>{@code gps-exif.png}: eXIf(GPS), tEXt, iTXt, IEND 뒤 바이트</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class UploadProfileImageFacadeTest {

    private static final String BIG_ENDIAN_JPEG = "gps-exif-big-endian.jpg";
    private static final String LITTLE_ENDIAN_JPEG = "gps-exif-little-endian.jpg";
    private static final String PNG = "gps-exif.png";

    /** 픽스처의 위도·경도 RATIONAL 3개씩(도, 분, 초×100). */
    private static final long[] LATITUDE = {37, 1, 33, 1, 5940, 100};
    private static final long[] LONGITUDE = {126, 1, 58, 1, 4080, 100};

    /** GPS IFD 포인터 항목의 앞 8바이트: 태그 0x8825, 타입 LONG(4), 개수 1. */
    private static final byte[] GPS_POINTER_MM = {(byte) 0x88, 0x25, 0x00, 0x04, 0x00, 0x00, 0x00, 0x01};
    private static final byte[] GPS_POINTER_II = {0x25, (byte) 0x88, 0x04, 0x00, 0x01, 0x00, 0x00, 0x00};

    private static final int APP1 = 0xE1;

    @Mock
    private FileStoragePort fileStoragePort;

    private UploadProfileImageFacade facade;

    @BeforeEach
    void setUp() {
        facade = new UploadProfileImageFacade(fileStoragePort);
    }

    @Nested
    @DisplayName("JPEG에서 위치·기기 정보가 빠진다")
    class JpegLocation {

        @Test
        @DisplayName("빅엔디언 EXIF·XMP·COM·EOI 뒤 두 번째 JPEG가 저장되지 않는다")
        void bigEndian() {
            byte[] original = fixture(BIG_ENDIAN_JPEG);
            byte[] secondary = Arrays.copyOfRange(original, lastIndexOf(original, bytes(0xFF, 0xD8, 0xFF, 0xE0)),
                    original.length);
            List<byte[]> secrets = List.of(
                    GPS_POINTER_MM,
                    rationals(LATITUDE, ByteOrder.BIG_ENDIAN),
                    rationals(LONGITUDE, ByteOrder.BIG_ENDIAN),
                    ascii("SNSG-FixtureCam"),
                    ascii("FX-1000"),
                    ascii("http://ns.adobe.com/xap/1.0/"),
                    ascii("GPSLatitude"),
                    ascii("SNSG-COMMENT-MARKER"),
                    ascii("SNSG-SECONDARY-CAM"),
                    secondary);
            assertThat(secondary.length).isLessThan(original.length / 2);
            secrets.forEach(secret -> assertThat(indexOf(original, secret)).isNotNegative());

            byte[] stored = upload(original, "jpg");

            secrets.forEach(secret -> assertThat(indexOf(stored, secret)).isNegative());
            assertThat(Arrays.copyOfRange(stored, stored.length - 2, stored.length)).isEqualTo(bytes(0xFF, 0xD9));
        }

        @Test
        @DisplayName("리틀엔디언 EXIF의 GPS IFD가 저장되지 않는다")
        void littleEndian() {
            byte[] original = fixture(LITTLE_ENDIAN_JPEG);
            List<byte[]> secrets = List.of(
                    GPS_POINTER_II,
                    rationals(LATITUDE, ByteOrder.LITTLE_ENDIAN),
                    rationals(LONGITUDE, ByteOrder.LITTLE_ENDIAN));
            secrets.forEach(secret -> assertThat(indexOf(original, secret)).isNotNegative());

            byte[] stored = upload(original, "jpg");

            secrets.forEach(secret -> assertThat(indexOf(stored, secret)).isNegative());
        }

        @Test
        @DisplayName("디코딩에 쓰지 않는 마커(JPG 0xC8, JPGn 0xF0~0xFD, TEM)는 데이터째 지운다")
        void dropsNonDecodingMarkers() {
            byte[] soi = bytes(0xFF, 0xD8);
            byte[] dqt = segment(0xDB, bytes(0x00, 1, 2, 3));
            byte[] sof = segment(0xC0, bytes(8, 0, 16, 0, 16, 1, 1, 0x11, 0));
            byte[] dht = segment(0xC4, bytes(0x00, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5));
            byte[] dri = segment(0xDD, bytes(0, 4));
            byte[] sos = segment(0xDA, bytes(1, 1, 0x00, 0, 63, 0));
            byte[] scan = bytes(0x12, 0xFF, 0x00, 0x34);
            byte[] eoi = bytes(0xFF, 0xD9);
            byte[] jpg = segment(0xC8, ascii("GPS 37.5665N in JPG marker"));
            byte[] jpg0 = segment(0xF0, ascii("GPS 37.5665N in JPG0"));
            byte[] jpg13 = segment(0xFD, ascii("GPS 37.5665N in JPG13"));
            byte[] tem = bytes(0xFF, 0x01);
            byte[] original = concat(soi, jpg, dqt, jpg0, sof, tem, dht, jpg13, dri, sos, scan, eoi);

            byte[] stored = upload(original, "jpg");

            assertThat(stored).isEqualTo(concat(soi, dqt, sof, dht, dri, sos, scan, eoi));
        }
    }

    @Nested
    @DisplayName("회전 정보는 Orientation 하나만 든 EXIF로 남는다")
    class Orientation {

        @ParameterizedTest
        @ValueSource(strings = {BIG_ENDIAN_JPEG, LITTLE_ENDIAN_JPEG})
        @DisplayName("저장된 EXIF의 IFD0은 Orientation 하나뿐이고 값이 원본과 같다")
        void keepsOnlyOrientation(String name) {
            byte[] original = fixture(name);
            int expected = BIG_ENDIAN_JPEG.equals(name) ? 6 : 8;
            assertThat(readIfd0(app1Segments(original).get(0)).orientation()).isEqualTo(expected);

            byte[] stored = upload(original, "jpg");

            List<byte[]> app1 = app1Segments(stored);
            assertThat(app1).hasSize(1);
            ExifIfd0 ifd0 = readIfd0(app1.get(0));
            assertThat(ifd0.tags()).containsExactly(0x0112);
            assertThat(ifd0.orientation()).isEqualTo(expected);
            assertThat(ifd0.nextIfdOffset()).isZero();
        }

        static Stream<Arguments> withoutUsableOrientation() {
            byte[] original = fixture(LITTLE_ENDIAN_JPEG);
            // II 픽스처의 Orientation 항목: 태그 0x0112, SHORT, 개수 1, 값 8
            byte[] entry = bytes(0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x08, 0x00);
            int at = indexOf(original, entry);
            int tiff = indexOf(original, ascii("Exif\0\0")) + 6;

            byte[] one = original.clone();
            one[at + 8] = 0x01;
            byte[] missing = original.clone();
            missing[at] = 0x31; // 0x0131(Software)로 바꿔 Orientation이 없게 한다
            byte[] brokenByteOrder = original.clone();
            brokenByteOrder[tiff] = 'X';
            brokenByteOrder[tiff + 1] = 'X';
            byte[] brokenIfdOffset = original.clone();
            brokenIfdOffset[tiff + 4] = (byte) 0xF0;
            brokenIfdOffset[tiff + 5] = (byte) 0xFF;
            return Stream.of(
                    Arguments.of("Orientation 1", one),
                    Arguments.of("Orientation 없음", missing),
                    Arguments.of("바이트 순서가 깨진 EXIF", brokenByteOrder),
                    Arguments.of("IFD0 오프셋이 EXIF 밖인 EXIF", brokenIfdOffset));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("withoutUsableOrientation")
        @DisplayName("Orientation이 1·없음·읽을 수 없음이면 APP1 없이 저장한다")
        void dropsExifWithoutUsableOrientation(String description, byte[] original) {
            assertThat(app1Segments(original)).isNotEmpty();

            byte[] stored = upload(original, "jpg");

            assertThat(app1Segments(stored)).isEmpty();
        }
    }

    @Nested
    @DisplayName("화질이 바뀌지 않는다")
    class Lossless {

        @ParameterizedTest
        @ValueSource(strings = {BIG_ENDIAN_JPEG, LITTLE_ENDIAN_JPEG, PNG})
        @DisplayName("디코드한 크기와 모든 픽셀이 원본과 같다")
        void samePixels(String name) {
            byte[] original = fixture(name);
            BufferedImage before = decode(original);

            BufferedImage after = decode(upload(original, name.endsWith(".png") ? "png" : "jpg"));

            assertThat(before).isNotNull();
            assertThat(after).isNotNull();
            assertThat(after.getWidth()).isEqualTo(before.getWidth());
            assertThat(after.getHeight()).isEqualTo(before.getHeight());
            for (int y = 0; y < before.getHeight(); y++) {
                for (int x = 0; x < before.getWidth(); x++) {
                    assertThat(after.getRGB(x, y)).as("(%d, %d)", x, y).isEqualTo(before.getRGB(x, y));
                }
            }
        }

        @Test
        @DisplayName("JFIF·ICC_PROFILE·Adobe와 디코딩 마커·압축 데이터는 바이트 그대로 남고 다른 APPn은 빠진다")
        void keepsAllowedSegmentsAsIs() {
            byte[] jfif = segment(0xE0, concat(ascii("JFIF\0"), bytes(1, 2, 0, 0, 1, 0, 1, 0, 0)));
            byte[] icc = segment(0xE2, concat(ascii("ICC_PROFILE\0"), bytes(1, 1), ascii("fake-icc-data")));
            byte[] mpf = segment(0xE2, concat(ascii("MPF\0"), ascii("MM-multi-picture")));
            byte[] adobe = segment(0xEE, concat(ascii("Adobe"), bytes(0, 100, 0, 0, 0, 0, 1)));
            byte[] photoshop = segment(0xED, ascii("Photoshop 3.0\0IPTC-location"));
            byte[] exif = segment(APP1, concat(ascii("Exif\0\0"), bytes(
                    'M', 'M', 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
                    0x00, 0x01, 0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, 0x03, 0x00, 0x00,
                    0x00, 0x00, 0x00, 0x00)));
            byte[] dqt = segment(0xDB, bytes(0x00, 1, 2, 3));
            byte[] sof = segment(0xC2, bytes(8, 0, 16, 0, 16, 1, 1, 0x11, 0));
            byte[] dht = segment(0xC4, bytes(0x00, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5));
            byte[] sos = segment(0xDA, bytes(1, 1, 0x00, 0, 63, 0));
            // 압축 데이터 안의 FF 00(스터핑)과 RSTn은 데이터다
            byte[] scan1 = bytes(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD0, 0x56);
            byte[] scan2 = bytes(0x78, 0xFF, 0xD7, 0x9A);
            byte[] soi = bytes(0xFF, 0xD8);
            byte[] eoi = bytes(0xFF, 0xD9);
            byte[] original = concat(soi, jfif, exif, icc, mpf, adobe, photoshop, dqt, sof, dht, sos, scan1,
                    dht, sos, scan2, eoi, ascii("trailing"));

            byte[] stored = upload(original, "jpg");

            byte[] minimalExif = concat(bytes(0xFF, APP1, 0x00, 0x22), Arrays.copyOfRange(exif, 4, exif.length));
            assertThat(stored).isEqualTo(concat(soi, jfif, minimalExif, icc, adobe, dqt, sof, dht, sos, scan1,
                    dht, sos, scan2, eoi));
        }
    }

    @Nested
    @DisplayName("PNG에서 메타데이터 청크가 빠진다")
    class PngChunks {

        private static final Set<String> KEPT = Set.of(
                "IHDR", "PLTE", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "pHYs", "IDAT", "IEND");

        @Test
        @DisplayName("허용 목록의 청크만 원본 순서·바이트로 남고 IEND 뒤에 아무것도 없다")
        void keepsOnlyAllowedChunks() {
            byte[] fixture = fixture(PNG);
            byte[] original = insertAfterIhdr(fixture, concat(
                    chunk("zTXt", ascii("Comment\0\0compressed")),
                    chunk("tIME", bytes(0x07, 0xEA, 11, 30, 12, 0, 0)),
                    chunk("acTL", bytes(0, 0, 0, 1, 0, 0, 0, 0)),
                    chunk("snSg", ascii("private-gps 37.5665"))));
            List<Chunk> originalChunks = chunks(original);
            assertThat(originalChunks).extracting(Chunk::type)
                    .contains("eXIf", "tEXt", "iTXt", "zTXt", "tIME", "acTL", "snSg");
            assertThat(indexOf(original, ascii("SNSG-PNG-TRAILER"))).isNotNegative();

            byte[] stored = upload(original, "png");

            List<Chunk> storedChunks = chunks(stored);
            assertThat(storedChunks).extracting(Chunk::type)
                    .allMatch(KEPT::contains)
                    .doesNotContain("eXIf", "tEXt", "iTXt", "zTXt", "tIME");
            assertThat(storedChunks.get(storedChunks.size() - 1).type()).isEqualTo("IEND");
            assertThat(storedChunks.get(storedChunks.size() - 1).end()).isEqualTo(stored.length);
            assertThat(storedChunks).extracting(Chunk::bytes)
                    .containsExactlyElementsOf(originalChunks.stream()
                            .filter(chunk -> KEPT.contains(chunk.type()))
                            .map(Chunk::bytes)
                            .toList());
        }
    }

    @Nested
    @DisplayName("구조가 깨진 파일은 INVALID_PROFILE_IMAGE이고 저장하지 않는다")
    class Broken {

        static Stream<Arguments> brokenFiles() {
            byte[] soi = bytes(0xFF, 0xD8);
            byte[] jfif = segment(0xE0, concat(ascii("JFIF\0"), bytes(1, 2, 0, 0, 1, 0, 1, 0, 0)));
            byte[] dqt = segment(0xDB, bytes(0x00, 1, 2, 3));
            byte[] jpeg = fixture(LITTLE_ENDIAN_JPEG);

            byte[] png = fixture(PNG);
            byte[] signature = Arrays.copyOf(png, 8);
            byte[] iend = chunk("IEND", new byte[0]);
            byte[] ihdrTooLong = concat(signature, bytes(0x7F, 0xFF, 0xFF, 0xFF), ascii("IHDR"), new byte[20]);
            int iendAt = indexOf(png, ascii("IEND")) - 4;

            return Stream.of(
                    Arguments.of("JPEG 세그먼트 길이가 파일 끝을 넘는다", concat(soi, bytes(0xFF, 0xE1, 0xFF, 0xF0), ascii("Exif"))),
                    Arguments.of("JPEG에 SOS가 없다", concat(soi, jfif, dqt, bytes(0xFF, 0xD9))),
                    Arguments.of("JPEG가 중간에 잘려 EOI가 없다", Arrays.copyOf(jpeg, jpeg.length - 10)),
                    Arguments.of("JPEG 마커 자리에 FF가 아닌 바이트가 온다", concat(soi, jfif, ascii("X"), dqt)),
                    Arguments.of("PNG 청크 길이가 파일 끝을 넘는다", ihdrTooLong),
                    Arguments.of("PNG 첫 청크가 IHDR가 아니다", concat(signature, chunk("tEXt", ascii("a\0b")), iend)),
                    Arguments.of("PNG에 IEND가 없다", Arrays.copyOf(png, iendAt)));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("brokenFiles")
        @DisplayName("깨진 파일")
        void rejects(String description, byte[] content) {
            assertThatThrownBy(() -> facade.upload(content))
                    .isInstanceOf(BusinessException.class)
                    .extracting(exception -> ((BusinessException) exception).getErrorCode())
                    .isEqualTo(UserErrorCode.INVALID_PROFILE_IMAGE);
            verifyNoInteractions(fileStoragePort);
        }
    }

    private byte[] upload(byte[] content, String extension) {
        facade.upload(content);
        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(fileStoragePort).store(captor.capture(), eq(extension));
        return captor.getValue();
    }

    // --- 픽스처와 바이트 도구 ---

    private static byte[] fixture(String name) {
        try (InputStream in = UploadProfileImageFacadeTest.class.getResourceAsStream("/profile-image/" + name)) {
            assertThat(in).as(name).isNotNull();
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BufferedImage decode(byte[] content) {
        try {
            return ImageIO.read(new ByteArrayInputStream(content));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] rationals(long[] values, ByteOrder order) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * 4).order(order);
        for (long value : values) {
            buffer.putInt((int) value);
        }
        return buffer.array();
    }

    /** SOI 뒤 첫 SOS 앞까지의 APP1 세그먼트 내용(길이 뒤 바이트). */
    private static List<byte[]> app1Segments(byte[] jpeg) {
        List<byte[]> result = new ArrayList<>();
        int position = 2;
        while (position + 4 <= jpeg.length && (jpeg[position] & 0xFF) == 0xFF) {
            int marker = jpeg[position + 1] & 0xFF;
            if (marker == 0xDA || marker == 0xD9) {
                break;
            }
            int length = ((jpeg[position + 2] & 0xFF) << 8) | (jpeg[position + 3] & 0xFF);
            if (marker == APP1) {
                result.add(Arrays.copyOfRange(jpeg, position + 4, position + 2 + length));
            }
            position += 2 + length;
        }
        return result;
    }

    private record ExifIfd0(List<Integer> tags, int orientation, long nextIfdOffset) {
    }

    private static ExifIfd0 readIfd0(byte[] app1) {
        assertThat(Arrays.copyOf(app1, 6)).isEqualTo(ascii("Exif\0\0"));
        ByteBuffer tiff = ByteBuffer.wrap(app1, 6, app1.length - 6).slice();
        tiff.order(tiff.get(0) == 'M' ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
        int ifd0 = tiff.getInt(4);
        int count = tiff.getShort(ifd0) & 0xFFFF;
        List<Integer> tags = new ArrayList<>();
        int orientation = 0;
        for (int i = 0; i < count; i++) {
            int entry = ifd0 + 2 + 12 * i;
            int tag = tiff.getShort(entry) & 0xFFFF;
            tags.add(tag);
            if (tag == 0x0112) {
                orientation = tiff.getShort(entry + 8) & 0xFFFF;
            }
        }
        long next = tiff.getInt(ifd0 + 2 + 12 * count) & 0xFFFFFFFFL;
        return new ExifIfd0(tags, orientation, next);
    }

    private record Chunk(String type, byte[] bytes, int end) {
    }

    private static List<Chunk> chunks(byte[] png) {
        List<Chunk> result = new ArrayList<>();
        int position = 8;
        while (position + 12 <= png.length) {
            int length = ByteBuffer.wrap(png, position, 4).getInt();
            String type = new String(png, position + 4, 4, StandardCharsets.ISO_8859_1);
            int end = position + 12 + length;
            result.add(new Chunk(type, Arrays.copyOfRange(png, position, end), end));
            position = end;
            if ("IEND".equals(type)) {
                break;
            }
        }
        return result;
    }

    private static byte[] chunk(String type, byte[] data) {
        byte[] typeBytes = ascii(type);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        return concat(ByteBuffer.allocate(4).putInt(data.length).array(), typeBytes, data,
                ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private static byte[] insertAfterIhdr(byte[] png, byte[] chunks) {
        int ihdrEnd = 8 + 12 + ByteBuffer.wrap(png, 8, 4).getInt();
        return concat(Arrays.copyOf(png, ihdrEnd), chunks, Arrays.copyOfRange(png, ihdrEnd, png.length));
    }

    private static byte[] segment(int marker, byte[] payload) {
        return concat(bytes(0xFF, marker, (payload.length + 2) >> 8, (payload.length + 2) & 0xFF), payload);
    }

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    private static int indexOf(byte[] source, byte[] target) {
        outer:
        for (int i = 0; i <= source.length - target.length; i++) {
            for (int j = 0; j < target.length; j++) {
                if (source[i + j] != target[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static int lastIndexOf(byte[] source, byte[] target) {
        for (int i = source.length - target.length; i >= 0; i--) {
            if (Arrays.equals(source, i, i + target.length, target, 0, target.length)) {
                return i;
            }
        }
        return -1;
    }
}
