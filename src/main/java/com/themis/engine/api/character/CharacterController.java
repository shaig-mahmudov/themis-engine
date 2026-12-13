package com.themis.engine.api.character;

import com.themis.engine.api.character.request.ApplyConditionRequest;
import com.themis.engine.api.character.request.ConfigureSpellcastingRequest;
import com.themis.engine.api.character.request.CreateCharacterRequest;
import com.themis.engine.api.character.request.EquipArmorRequest;
import com.themis.engine.api.character.request.EquipItemRequest;
import com.themis.engine.api.character.request.EquipWeaponRequest;
import com.themis.engine.api.character.response.CharacterResponse;
import com.themis.engine.api.character.response.StatBreakdownResponse;
import com.themis.engine.api.common.IfMatchHeaderParser;
import com.themis.engine.api.common.dto.PagedResponse;
import com.themis.engine.api.event.AuditEventApiMapper;
import com.themis.engine.api.event.response.AuditEventResponse;
import com.themis.engine.application.character.CharacterCommandService;
import com.themis.engine.application.character.CharacterQueryService;
import com.themis.engine.application.character.command.ConfigureSpellcastingCommand;
import com.themis.engine.application.event.AuditEventQueryService;
import com.themis.engine.domain.ActionType;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.PageResult;
import com.themis.engine.domain.StatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Spring REST Controller exposing character management operations.
 */
@RestController
@RequestMapping({"/api/v1/characters", "/api/characters"})
@Validated
public class CharacterController {

    private final CharacterCommandService characterCommandService;
    private final CharacterQueryService characterQueryService;
    private final CharacterApiMapper mapper;
    private final AuditEventQueryService auditEventQueryService;
    private final AuditEventApiMapper auditEventApiMapper;

    public CharacterController(
        CharacterCommandService characterCommandService,
        CharacterQueryService characterQueryService,
        CharacterApiMapper mapper,
        AuditEventQueryService auditEventQueryService,
        AuditEventApiMapper auditEventApiMapper
    ) {
        this.characterCommandService = characterCommandService;
        this.characterQueryService = characterQueryService;
        this.mapper = mapper;
        this.auditEventQueryService = auditEventQueryService;
        this.auditEventApiMapper = auditEventApiMapper;
    }

    @PostMapping
    public ResponseEntity<CharacterResponse> createCharacter(@Valid @RequestBody CreateCharacterRequest request) {
        Character character = mapper.toDomain(request);
        Character saved = characterCommandService.createCharacter(character);
        return buildResponse(HttpStatus.CREATED, saved);
    }

    @GetMapping
    public ResponseEntity<PagedResponse<CharacterResponse>> listCharacters(
        @RequestParam(required = false) @Size(max = 255, message = "Name filter must not exceed 255 characters") String name,
        @RequestParam(defaultValue = "0") @Min(value = 0, message = "Page index cannot be negative") int page,
        @RequestParam(defaultValue = "20") @Min(value = 1, message = "Page size must be at least 1") @Max(value = 100, message = "Page size cannot exceed 100") int size
    ) {
        PageResult<Character> result = characterQueryService.listCharacters(name, page, size);
        List<CharacterResponse> items = result.items().stream().map(mapper::toResponse).toList();
        return ResponseEntity.ok(new PagedResponse<>(
            items,
            result.page(),
            result.size(),
            result.totalElements(),
            result.totalPages(),
            (result.page() + 1) < result.totalPages()
        ));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CharacterResponse> getCharacter(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id
    ) {
        return characterQueryService.getCharacter(id)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/stats/explain")
    public ResponseEntity<Map<StatType, StatBreakdownResponse>> explainAllStats(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id
    ) {
        return characterQueryService.explainAllStats(id)
            .map(mapper::toStatBreakdownResponseMap)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/stats/{statType}/explain")
    public ResponseEntity<StatBreakdownResponse> explainStat(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @PathVariable StatType statType,
        @RequestParam(required = false) @Size(max = 255, message = "Weapon ID must not exceed 255 characters") String weaponId
    ) {
        return characterQueryService.explainStat(id, statType, weaponId)
            .map(mapper::toStatBreakdownResponse)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/events")
    public ResponseEntity<PagedResponse<AuditEventResponse>> listCharacterEvents(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestParam(defaultValue = "0") @Min(value = 0, message = "Page index cannot be negative") int page,
        @RequestParam(defaultValue = "20") @Min(value = 1, message = "Page size must be at least 1") @Max(value = 100, message = "Page size cannot exceed 100") int size
    ) {
        return ResponseEntity.ok(auditEventApiMapper.toPagedResponse(
            auditEventQueryService.listCharacterEvents(id, page, size)
        ));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteCharacter(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.deleteCharacter(id, expectedVersion)
            ? ResponseEntity.noContent().build()
            : ResponseEntity.notFound().build();
    }

    @PostMapping("/{id}/equip-item")
    public ResponseEntity<CharacterResponse> equipItem(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody EquipItemRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.equipItem(id, mapper.toDomain(request), expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}/items/{itemId}")
    public ResponseEntity<CharacterResponse> deleteEquippedItem(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @PathVariable @NotBlank(message = "Item ID cannot be blank") String itemId,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.unequipItem(id, itemId, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/equip-weapon")
    public ResponseEntity<CharacterResponse> equipWeapon(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody EquipWeaponRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.equipWeapon(id, mapper.toDomain(request), expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}/weapons/{weaponId}")
    public ResponseEntity<CharacterResponse> deleteEquippedWeapon(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @PathVariable @NotBlank(message = "Weapon ID cannot be blank") String weaponId,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.unequipWeapon(id, weaponId, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/equip-armor")
    public ResponseEntity<CharacterResponse> equipArmor(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody EquipArmorRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.equipArmor(id, mapper.toDomain(request), expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}/armors/{armorId}")
    public ResponseEntity<CharacterResponse> deleteEquippedArmor(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @PathVariable @NotBlank(message = "Armor ID cannot be blank") String armorId,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.unequipArmor(id, armorId, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}/conditions/{conditionId}")
    public ResponseEntity<CharacterResponse> removeCondition(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @PathVariable @NotBlank(message = "Condition ID cannot be blank") String conditionId,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.removeCondition(id, conditionId, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/apply-condition")
    public ResponseEntity<CharacterResponse> applyCondition(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody ApplyConditionRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.applyCondition(id, mapper.toDomain(request), expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/rest")
    public ResponseEntity<CharacterResponse> restCharacter(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.restCharacter(id, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/damage")
    public ResponseEntity<CharacterResponse> damageCharacter(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam @PositiveOrZero(message = "Damage amount cannot be negative") int amount
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.damageCharacter(id, amount, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/heal")
    public ResponseEntity<CharacterResponse> healCharacter(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam @PositiveOrZero(message = "Healing amount cannot be negative") int amount
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.healCharacter(id, amount, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/start-turn")
    public ResponseEntity<CharacterResponse> startTurn(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.startTurn(id, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/consume-action")
    public ResponseEntity<CharacterResponse> consumeAction(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam ActionType type
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.consumeAction(id, type, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/spellcasting")
    public ResponseEntity<CharacterResponse> configureSpellcasting(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @Valid @RequestBody ConfigureSpellcastingRequest request
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        StatType attribute;
        try {
            attribute = StatType.valueOf(request.castingAttribute().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid casting attribute: " + request.castingAttribute());
        }

        ConfigureSpellcastingCommand command = new ConfigureSpellcastingCommand(
            id,
            request.casterLevel(),
            attribute,
            request.maxSlots()
        );

        return characterCommandService.configureSpellcasting(command, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/spellcasting/consume-slot")
    public ResponseEntity<CharacterResponse> consumeSpellSlot(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam @Min(value = 0, message = "Spell level must be between 0 and 9") @Max(value = 9, message = "Spell level must be between 0 and 9") int spellLevel
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.consumeSpellSlot(id, spellLevel, expectedVersion)
            .map(c -> buildResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    private ResponseEntity<CharacterResponse> buildResponse(HttpStatus status, Character character) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (character.getVersion() != null) {
            builder.eTag("\"" + character.getVersion() + "\"");
        }
        return builder.body(mapper.toResponse(character));
    }
}
