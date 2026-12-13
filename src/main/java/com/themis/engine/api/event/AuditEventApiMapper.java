package com.themis.engine.api.event;

import com.themis.engine.api.common.dto.PagedResponse;
import com.themis.engine.api.event.response.AuditEventResponse;
import com.themis.engine.domain.PageResult;
import com.themis.engine.domain.event.AuditEventRecord;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Component mapping domain {@link AuditEventRecord} projections to API response DTOs.
 */
@Component
public class AuditEventApiMapper {

    public AuditEventResponse toResponse(AuditEventRecord record) {
        Objects.requireNonNull(record, "AuditEventRecord cannot be null");
        return new AuditEventResponse(
            record.eventId(),
            record.eventType(),
            record.occurredAt(),
            record.characterId(),
            record.targetCharacterId(),
            record.encounterId(),
            record.summary(),
            record.details()
        );
    }

    public PagedResponse<AuditEventResponse> toPagedResponse(PageResult<AuditEventRecord> result) {
        Objects.requireNonNull(result, "PageResult cannot be null");
        List<AuditEventResponse> items = result.items().stream().map(this::toResponse).toList();
        return new PagedResponse<>(
            items,
            result.page(),
            result.size(),
            result.totalElements(),
            result.totalPages(),
            (result.page() + 1) < result.totalPages()
        );
    }
}
