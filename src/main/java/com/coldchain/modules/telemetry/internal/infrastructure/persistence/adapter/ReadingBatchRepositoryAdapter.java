package com.coldchain.modules.telemetry.internal.infrastructure.persistence.adapter;

import com.coldchain.modules.telemetry.internal.domain.model.ReadingBatch;
import com.coldchain.modules.telemetry.internal.domain.repository.ReadingBatchRepository;
import com.coldchain.modules.telemetry.internal.infrastructure.persistence.jpa.ReadingBatchJpaRepository;
import com.coldchain.modules.telemetry.internal.infrastructure.persistence.mapper.TelemetryPersistenceMapper;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class ReadingBatchRepositoryAdapter implements ReadingBatchRepository {

    private final ReadingBatchJpaRepository batches;

    private final TelemetryPersistenceMapper mapper;

    public ReadingBatchRepositoryAdapter(ReadingBatchJpaRepository batches,
            TelemetryPersistenceMapper mapper) {
        this.batches = batches;
        this.mapper = mapper;
    }

    @Override
    public ReadingBatch save(ReadingBatch batch) {
        try {
            batches.saveAndFlush(mapper.toEntity(batch));
        } catch (DataIntegrityViolationException cause) {
            throw TelemetryConstraintTranslation.translate(cause);
        }
        return batch;
    }

    @Override
    public Optional<ReadingBatch> findByIdempotencyKey(UUID organizationId, String idempotencyKey) {
        return batches.findByOrganizationIdAndIdempotencyKey(organizationId, idempotencyKey)
                .map(mapper::toDomain);
    }
}
