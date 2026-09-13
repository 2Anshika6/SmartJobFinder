package com.jobfinder.resume;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ResumeMasterRepository extends JpaRepository<ResumeMaster, Long> {

    Optional<ResumeMaster> findFirstByUserIdOrderByUploadedAtDesc(Long userId);

    Optional<ResumeMaster> findByUserIdAndContentSha256(Long userId, String contentSha256);
}
