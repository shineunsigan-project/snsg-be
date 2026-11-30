package com.shineunsigan.snsg.user.application;

import org.springframework.stereotype.Service;

import com.shineunsigan.snsg.user.application.port.in.UploadProfileImageUseCase;
import com.shineunsigan.snsg.user.application.port.out.FileStoragePort;
import com.shineunsigan.snsg.user.domain.model.ProfileImage;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class UploadProfileImageFacade implements UploadProfileImageUseCase {

    private final FileStoragePort fileStoragePort;

    /**
     * 사진은 바이트를 보고 형식을 판별한다. 클라이언트가 보낸 확장자나 Content-Type은 믿지 않는다.
     * 사진은 공개되므로 위치·기기 정보 등 메타데이터를 지운 바이트를 저장한다.
     * JPEG는 Orientation이 2~8이면 회전 정보만 다시 넣고, PNG는 회전 정보를 남기지 않는다.
     * 저장만 하므로 트랜잭션을 걸지 않는다.
     */
    @Override
    public String upload(byte[] content) {
        ProfileImage image = ProfileImage.detect(content);
        return fileStoragePort.store(image.stripMetadata(content), image.extension());
    }
}
