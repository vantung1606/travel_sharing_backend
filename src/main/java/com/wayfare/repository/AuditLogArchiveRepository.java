package com.wayfare.repository;

import com.wayfare.entity.AuditLogArchive;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AuditLogArchiveRepository extends JpaRepository<AuditLogArchive, Long> {
    List<AuditLogArchive> findAllByOrderByArchivedAtDesc();
}

