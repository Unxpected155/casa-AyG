package com.casaayg.earmark;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.casaayg.domain.Text.PlaceName;
import com.casaayg.earmark.EarmarkService.EarmarkChanges;
import com.casaayg.earmark.EarmarkService.EarmarkView;
import com.casaayg.earmark.EarmarkService.Earmarks;
import com.casaayg.earmark.EarmarkService.FinishAction;
import com.casaayg.earmark.EarmarkService.NewEarmark;
import com.casaayg.earmark.EarmarkService.Repeat;
import com.casaayg.earmark.EarmarkService.RepeatUnit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Apartados. Los DTO de entrada NO tienen spaceId, createdBy, id, saldo ni estado (mass assignment).
 * Meter y sacar dinero del sobre se hace con /transfers, como cualquier dinero movido.
 */
@RestController
@Validated
@RequestMapping("/api/spaces/{spaceId}/earmarks")
class EarmarkController {

    private final EarmarkService earmarks;

    EarmarkController(EarmarkService earmarks) {
        this.earmarks = earmarks;
    }

    record RepeatRequest(@NotNull RepeatUnit unit, Integer every, @Size(max = 12) List<Integer> months) {
        Repeat toRepeat() {
            return new Repeat(unit, every, months);
        }
    }

    /** {@code placeId} (un sobre que ya existe) o {@code name} + {@code parentId} (un sobre nuevo). */
    record EarmarkRequest(UUID placeId, String name, UUID parentId, @NotNull UUID categoryId,
                          @NotNull LocalDate dueDate, BigDecimal target, boolean strict, @Valid RepeatRequest repeat) {
        NewEarmark toNew() {
            if ((placeId == null) == (name == null)) {
                throw new IllegalArgumentException("un sobre o un nombre");
            }
            return new NewEarmark(placeId, name == null ? null : new PlaceName(name), parentId, categoryId, dueDate,
                target, strict, repeat == null ? null : repeat.toRepeat());
        }
    }

    record EarmarkUpdate(@NotNull UUID categoryId, @NotNull LocalDate dueDate, BigDecimal target, boolean strict,
                         @Valid RepeatRequest repeat) {
        EarmarkChanges toChanges() {
            return new EarmarkChanges(categoryId, dueDate, target, strict, repeat == null ? null : repeat.toRepeat());
        }
    }

    record FinishRequest(@NotNull FinishAction action, UUID toPlace, LocalDate nextDate) {}

    @GetMapping
    Earmarks list(@PathVariable UUID spaceId) {
        return earmarks.list(spaceId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    EarmarkView create(@PathVariable UUID spaceId, @Valid @RequestBody EarmarkRequest body) {
        return earmarks.create(spaceId, body.toNew());
    }

    @PutMapping("/{id}")
    EarmarkView update(@PathVariable UUID spaceId, @PathVariable UUID id, @Valid @RequestBody EarmarkUpdate body) {
        return earmarks.update(spaceId, id, body.toChanges());
    }

    @PostMapping("/{id}/finish")
    EarmarkView finish(@PathVariable UUID spaceId, @PathVariable UUID id, @Valid @RequestBody FinishRequest body) {
        return earmarks.finish(spaceId, id, body.action(), body.toPlace(), body.nextDate());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(@PathVariable UUID spaceId, @PathVariable UUID id) {
        earmarks.release(spaceId, id);
    }
}
