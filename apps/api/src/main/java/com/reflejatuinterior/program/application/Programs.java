package com.reflejatuinterior.program.application;

import java.util.Optional;
import java.util.UUID;
import com.reflejatuinterior.program.domain.NewProgram;

public interface Programs {
    ProgramData create(UUID organizationId, NewProgram input);
    ProgramPage list(UUID organizationId, int page, int size);
    ProgramPage listExcluding(UUID organizationId,int page,int size,java.util.Set<UUID> excluded);
    Optional<ProgramData> find(UUID organizationId, UUID programId);
    ChangedStatus transition(UUID organizationId, UUID programId, String target, long expectedVersion);
    void requireEditable(UUID organizationId, UUID programId);
    ProgramData edit(UUID organizationId, UUID programId, NewProgram input, long expectedVersion);
    ProgramDeletionPreview deletionPreview(UUID organizationId, UUID programId);
    void delete(UUID organizationId, UUID programId, UUID actorId, long expectedVersion, String name, String previewToken);

    record ChangedStatus(String previousStatus, ProgramData program) {}
}
