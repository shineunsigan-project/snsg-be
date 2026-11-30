package com.shineunsigan.snsg.user.domain.model;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.shineunsigan.snsg.common.exception.BusinessException;
import com.shineunsigan.snsg.user.domain.exception.UserErrorCode;

/**
 * 프로필 사진으로 허용하는 이미지 형식. 파일 앞부분의 바이트(매직 넘버)로 판별한다.
 * 클라이언트가 보낸 Content-Type이나 확장자는 믿지 않는다. 바꿔서 보낼 수 있기 때문이다.
 */
public enum ProfileImage {

    PNG("png", new byte[] {(byte) 0x89, 'P', 'N', 'G'}),
    JPEG("jpg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});

    /** 5MB. 프로필 사진에 그 이상은 필요 없다. */
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    /** 업로드한 사진 경로의 앞부분. 이 값으로 시작하면 우리가 저장한 사진으로 본다. */
    public static final String UPLOADED_PATH_PREFIX = "/images/profiles/";

    /**
     * 업로드 API가 돌려주는 경로의 형태. 접두사 + 소문자 UUID + 허용 확장자뿐이다.
     * 하위 경로·{@code ..}·빈 파일명이 들어갈 틈을 두지 않는다. 삭제할 때 이 경로로 파일을 찾기 때문이다.
     */
    private static final Pattern UPLOADED_PATH = Pattern.compile(Pattern.quote(UPLOADED_PATH_PREFIX)
            + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.("
            + Arrays.stream(values()).map(ProfileImage::extension).collect(Collectors.joining("|")) + ")");

    private final String extension;
    private final byte[] signature;

    ProfileImage(String extension, byte[] signature) {
        this.extension = extension;
        this.signature = signature;
    }

    public String extension() {
        return extension;
    }

    public static ProfileImage detect(byte[] content) {
        if (content == null || content.length == 0 || content.length > MAX_BYTES) {
            throw new BusinessException(UserErrorCode.INVALID_PROFILE_IMAGE);
        }
        return Arrays.stream(values())
                .filter(image -> image.matches(content))
                .findFirst()
                .orElseThrow(() -> new BusinessException(UserErrorCode.INVALID_PROFILE_IMAGE));
    }

    /**
     * 공개되는 사진에서 위치(EXIF GPS)·기기 정보 등 메타데이터를 지운다. 디코드·재인코딩 없이 바이트를 옮겨 화질이 그대로다.
     * JPEG는 EXIF Orientation이 2~8이면 회전 정보만 다시 넣고, PNG는 회전 정보를 남기지 않는다.
     * 구조가 깨진 파일은 {@link UserErrorCode#INVALID_PROFILE_IMAGE}다.
     *
     * @param content {@link #detect}가 이 형식으로 판별한 바이트
     */
    public byte[] stripMetadata(byte[] content) {
        return switch (this) {
            case PNG -> PngMetadataStripper.strip(content);
            case JPEG -> JpegMetadataStripper.strip(content);
        };
    }

    /** 우리 접두사로 시작하는가. 형식이 맞는지는 {@link #isUploadedPath}가 본다. */
    public static boolean hasUploadedPathPrefix(String path) {
        return path != null && path.startsWith(UPLOADED_PATH_PREFIX);
    }

    /** 업로드 API가 만든 형태 그대로인가. 프로필 수정·가입·파일 삭제가 이 규칙 하나로 판정한다. */
    public static boolean isUploadedPath(String path) {
        return path != null && UPLOADED_PATH.matcher(path).matches();
    }

    private boolean matches(byte[] content) {
        if (content.length < signature.length) {
            return false;
        }
        return Arrays.equals(content, 0, signature.length, signature, 0, signature.length);
    }
}
