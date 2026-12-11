package com.themis.engine.api.encounter;

import com.themis.engine.api.common.IfMatchHeaderParser;
import com.themis.engine.api.encounter.request.AddParticipantRequest;
import com.themis.engine.api.encounter.request.CreateEncounterRequest;
import com.themis.engine.api.encounter.request.StartEncounterRequest;
import com.themis.engine.api.encounter.response.EncounterResponse;
import com.themis.engine.application.encounter.EncounterCommandService;
import com.themis.engine.application.encounter.EncounterQueryService;
import com.themis.engine.application.encounter.command.AddParticipantCommand;
import com.themis.engine.application.encounter.command.StartEncounterCommand;
import com.themis.engine.domain.Encounter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/encounters")
@Validated
public class EncounterController {

    private final EncounterCommandService encounterCommandService;
    private final EncounterQueryService encounterQueryService;
    private final EncounterApiMapper mapper;

    public EncounterController(
        EncounterCommandService encounterCommandService,
        EncounterQueryService encounterQueryService,
        EncounterApiMapper mapper
    ) {
        this.encounterCommandService = encounterCommandService;
        this.encounterQueryService = encounterQueryService;
        this.mapper = mapper;
    }

    @PostMapping
    public ResponseEntity<EncounterResponse> createEncounter(@Valid @RequestBody CreateEncounterRequest request) {
        Encounter encounter = encounterCommandService.createEncounter(request.name());
        return buildResponse(HttpStatus.CREATED, encounter);
    }

    @GetMapping("/{id}")
    public ResponseEntity<EncounterResponse> getEncounter(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id
    ) {
        return encounterQueryService.getEncounter(id)
            .map(e -> buildResponse(HttpStatus.OK, e))
            .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteEncounter(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return encounterCommandService.deleteEncounter(id, expectedVersion)
            ? ResponseEntity.noContent().build()
            : ResponseEntity.notFound().build();
    }

    @PostMapping("/{id}/participants")
    public ResponseEntity<EncounterResponse> addParticipant(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody AddParticipantRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        AddParticipantCommand command = new AddParticipantCommand(
            id,
            request.combatantId(),
            request.combatantType(),
            request.name(),
            request.dexterityModifier()
        );
        Encounter encounter = encounterCommandService.addParticipant(command, expectedVersion);
        return buildResponse(HttpStatus.OK, encounter);
    }

    @DeleteMapping("/{id}/participants/{combatantId}")
    public ResponseEntity<EncounterResponse> removeParticipant(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id,
        @PathVariable @NotBlank(message = "Combatant ID cannot be blank") String combatantId,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        Encounter encounter = encounterCommandService.removeParticipant(id, combatantId, expectedVersion);
        return buildResponse(HttpStatus.OK, encounter);
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<EncounterResponse> startEncounter(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody(required = false) StartEncounterRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        StartEncounterCommand command = new StartEncounterCommand(
            id,
            request != null ? request.manualRolls() : null
        );
        Encounter encounter = encounterCommandService.startEncounter(command, expectedVersion);
        return buildResponse(HttpStatus.OK, encounter);
    }

    @PostMapping("/{id}/next-turn")
    public ResponseEntity<EncounterResponse> nextTurn(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        Encounter encounter = encounterCommandService.nextTurn(id, expectedVersion);
        return buildResponse(HttpStatus.OK, encounter);
    }

    @PostMapping("/{id}/end")
    public ResponseEntity<EncounterResponse> endEncounter(
        @PathVariable @NotBlank(message = "Encounter ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        Encounter encounter = encounterCommandService.endEncounter(id, expectedVersion);
        return buildResponse(HttpStatus.OK, encounter);
    }

    private ResponseEntity<EncounterResponse> buildResponse(HttpStatus status, Encounter encounter) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (encounter.getVersion() != null) {
            builder.eTag("\"" + encounter.getVersion() + "\"");
        }
        return builder.body(mapper.toResponse(encounter));
    }
}
