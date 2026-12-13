package com.themis.engine.api.character;

import com.themis.engine.api.character.response.CharacterResponse;
import com.themis.engine.api.common.IfMatchHeaderParser;
import com.themis.engine.application.character.CharacterCommandService;
import com.themis.engine.domain.Character;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes deprecated unversioned {@code POST /api/characters/{id}/unequip-*} endpoints
 * with {@code Deprecation: true} headers so {@code /api/v1/characters} stays free of legacy routes.
 */
@RestController
@RequestMapping("/api/characters")
@Validated
public class LegacyCharacterController {

    private static final String HEADER_DEPRECATION = "Deprecation";

    private final CharacterCommandService characterCommandService;
    private final CharacterApiMapper mapper;

    public LegacyCharacterController(
        CharacterCommandService characterCommandService,
        CharacterApiMapper mapper
    ) {
        this.characterCommandService = characterCommandService;
        this.mapper = mapper;
    }

    @Operation(deprecated = true, summary = "Deprecated: use DELETE /api/v1/characters/{id}/items/{itemId} instead")
    @PostMapping("/{id}/unequip-item")
    public ResponseEntity<CharacterResponse> unequipItem(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam @NotBlank(message = "Item ID cannot be blank") String itemId
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.unequipItem(id, itemId, expectedVersion)
            .map(c -> buildDeprecatedResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @Operation(deprecated = true, summary = "Deprecated: use DELETE /api/v1/characters/{id}/weapons/{weaponId} instead")
    @PostMapping("/{id}/unequip-weapon")
    public ResponseEntity<CharacterResponse> unequipWeapon(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam @NotBlank(message = "Weapon ID cannot be blank") String weaponId
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.unequipWeapon(id, weaponId, expectedVersion)
            .map(c -> buildDeprecatedResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    @Operation(deprecated = true, summary = "Deprecated: use DELETE /api/v1/characters/{id}/armors/{armorId} instead")
    @PostMapping("/{id}/unequip-armor")
    public ResponseEntity<CharacterResponse> unequipArmor(
        @PathVariable @NotBlank(message = "Character ID cannot be blank") String id,
        @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
        @RequestParam @NotBlank(message = "Armor ID cannot be blank") String armorId
    ) {
        Long expectedVersion = IfMatchHeaderParser.parseExpectedVersion(ifMatch);
        return characterCommandService.unequipArmor(id, armorId, expectedVersion)
            .map(c -> buildDeprecatedResponse(HttpStatus.OK, c))
            .orElse(ResponseEntity.notFound().build());
    }

    private ResponseEntity<CharacterResponse> buildDeprecatedResponse(HttpStatus status, Character character) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status)
            .header(HEADER_DEPRECATION, "true");
        if (character.getVersion() != null) {
            builder.eTag("\"" + character.getVersion() + "\"");
        }
        return builder.body(mapper.toResponse(character));
    }
}
