package com.aegis.repository;

import com.aegis.model.Deployment;
import com.aegis.model.DeploymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface DeploymentRepository extends JpaRepository<Deployment, Long> {

    List<Deployment> findByProjectIdOrderByCreatedAtDesc(String projectId);

    Optional<Deployment> findByProjectIdAndStatus(String projectId, DeploymentStatus status);

    List<Deployment> findByStatus(DeploymentStatus status);

    Optional<Deployment> findByContainerId(String containerId);

    @Query("SELECT d FROM Deployment d WHERE d.projectId = :pid ORDER BY d.createdAt DESC LIMIT 1")
    Optional<Deployment> findLatestByProjectId(@Param("pid") String projectId);

    long countByProjectIdAndStatus(String projectId, DeploymentStatus status);

    /** FIX C-04: Find stale deployments stuck in active states after Gateway restart */
    @Query("SELECT d FROM Deployment d WHERE d.status IN ('PENDING','DEPLOYING','PROBATION') AND d.createdAt < :cutoff")
    List<Deployment> findStaleActiveDeployments(@Param("cutoff") LocalDateTime cutoff);

    /** Enterprise Req #11: Exportable audit log — deployments in date range */
    @Query("SELECT d FROM Deployment d WHERE d.projectId = :pid AND d.createdAt BETWEEN :from AND :to ORDER BY d.createdAt DESC")
    List<Deployment> findByProjectIdAndDateRange(
        @Param("pid") String projectId,
        @Param("from") LocalDateTime from,
        @Param("to") LocalDateTime to
    );
}
