package com.reflejatuinterior.program.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.EntityManager;
import com.reflejatuinterior.program.ProgramDirectory;
import com.reflejatuinterior.program.application.ProgramData;
import com.reflejatuinterior.program.application.ProgramDeletionPreview;
import com.reflejatuinterior.program.application.ProgramNotFound;
import com.reflejatuinterior.program.application.ProgramPage;
import com.reflejatuinterior.program.application.Programs;
import com.reflejatuinterior.program.domain.NewProgram;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JpaPrograms implements Programs {
    private final ProgramJpaRepository repository;
    private final EntityManager entityManager;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final tools.jackson.databind.ObjectMapper json;
    JpaPrograms(ProgramJpaRepository repository, EntityManager entityManager,
            org.springframework.jdbc.core.JdbcTemplate jdbc, tools.jackson.databind.ObjectMapper json) {
        this.repository = repository; this.entityManager = entityManager; this.jdbc = jdbc; this.json = json;
    }

    @Override public ProgramData create(UUID organizationId, NewProgram input) {
        return data(repository.saveAndFlush(new ProgramJpaEntity(organizationId, input.name(), input.description(),
                ProgramStatus.valueOf(input.initialStatus()), input.startDate(), input.endDate(), null)));
    }

    @Override public ProgramPage list(UUID organizationId, int page, int size) {
        // Fixed deterministic ordering; the existing (organization_id, id) unique index supports it.
        var result = repository.findByOrganizationId(organizationId, PageRequest.of(page, size, Sort.by("id").descending()));
        return new ProgramPage(result.getContent().stream().map(JpaPrograms::data).toList(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    @Override public Optional<ProgramData> find(UUID organizationId, UUID programId) {
        return repository.findByOrganizationIdAndId(organizationId, programId).map(JpaPrograms::data);
    }
    @Override public ProgramPage listExcluding(UUID org,int page,int size,java.util.Set<UUID> excluded) {
        if(excluded.isEmpty()) return list(org,page,size);
        var result=repository.findByOrganizationIdAndIdNotIn(org,excluded,PageRequest.of(page,size,Sort.by("id").descending()));
        return new ProgramPage(result.getContent().stream().map(JpaPrograms::data).toList(),page,size,result.getTotalElements(),result.getTotalPages());
    }

    @Override public ChangedStatus transition(UUID organizationId, UUID programId, String target, long expectedVersion) {
        var entity = repository.lockByOrganizationIdAndId(organizationId, programId)
                .orElseThrow(ProgramNotFound::new);
        // A previous read in this transaction must not hide a concurrent closure.
        entityManager.refresh(entity);
        var previous = entity.status().name();
        entity.transitionTo(ProgramStatus.valueOf(target), expectedVersion);
        return new ChangedStatus(previous, data(repository.saveAndFlush(entity)));
    }

    private static ProgramData data(ProgramJpaEntity entity) {
        return new ProgramData(entity.id(), entity.organizationId(), entity.name(), entity.description(),
                entity.status().name(), entity.startDate(), entity.endDate(), entity.version());
    }

    @Override public ProgramData edit(UUID org, UUID id, NewProgram input, long version) {
        var entity = repository.lockByOrganizationIdAndId(org,id).orElseThrow(ProgramNotFound::new);
        entityManager.refresh(entity);
        entity.edit(input,version);
        return data(repository.saveAndFlush(entity));
    }

    private String counts(UUID org, UUID id) {
        return jdbc.queryForObject("select rti.program_deletion_counts(?,?)::text",String.class,org,id);
    }

    private String token(ProgramData program, String counts) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest((program.toString()+"\n"+counts).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    @Override public ProgramDeletionPreview deletionPreview(UUID org, UUID id) {
        var program=find(org,id).orElseThrow(ProgramNotFound::new);
        var raw=counts(org,id);
        var values=new java.util.LinkedHashMap<String,Long>();
        json.readTree(raw).properties().forEach(entry -> values.put(entry.getKey(),entry.getValue().asLong()));
        return new ProgramDeletionPreview(program,java.util.Map.copyOf(values),token(program,raw));
    }

    @Override public void delete(UUID org, UUID id, UUID actor, long version, String name, String previewToken) {
        var entity=repository.lockByOrganizationIdAndId(org,id).orElseThrow(ProgramNotFound::new);
        entityManager.refresh(entity);
        if(entity.version()!=version) throw new ProgramDirectory.StateConflict("PROGRAM_VERSION_CONFLICT");
        if(!entity.name().equals(name)) throw new ProgramDirectory.StateConflict("PROGRAM_DELETE_CONFIRMATION_MISMATCH");
        var raw=counts(org,id);
        if(!token(data(entity),raw).equals(previewToken)) throw new ProgramDirectory.StateConflict("PROGRAM_DELETE_PREVIEW_CHANGED");
        var result=jdbc.queryForObject("select rti.delete_program(?,?,?,?,?,?::jsonb)",String.class,org,id,actor,version,name,raw);
        if(!"DELETED".equals(result)) {
            if("NOT_FOUND".equals(result)) throw new ProgramNotFound();
            if("DENIED".equals(result)) throw new com.reflejatuinterior.identity.OrganizationAccess.Denied();
            throw new ProgramDirectory.StateConflict("PROGRAM_DELETE_"+result);
        }
        entityManager.detach(entity);
    }

    @Override public void requireEditable(UUID organizationId, UUID programId) {
        var entity = repository.lockByOrganizationIdAndId(organizationId, programId)
                .orElseThrow(ProgramNotFound::new);
        entityManager.refresh(entity);
        if (entity.status() == ProgramStatus.COMPLETED || entity.status() == ProgramStatus.CANCELLED) {
            throw new ProgramDirectory.StateConflict("PROGRAM_READ_ONLY");
        }
    }
}
