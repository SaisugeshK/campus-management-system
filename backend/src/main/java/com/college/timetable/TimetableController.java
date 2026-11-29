package com.college.timetable;

import com.college.timetable.TimetableDtos.*;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class TimetableController {

    private final TimetableService timetables;
    private final SessionService sessions;

    public TimetableController(TimetableService timetables, SessionService sessions) {
        this.timetables = timetables;
        this.sessions = sessions;
    }

    @GetMapping("/timetables/slots")
    public List<SlotView> slots() {
        return timetables.slots();
    }

    @GetMapping("/timetables")
    public List<VersionView> versions(@RequestParam UUID termId, @RequestParam UUID sectionId) {
        return timetables.versions(termId, sectionId);
    }

    @GetMapping("/timetables/published")
    public VersionDetail published(@RequestParam UUID termId, @RequestParam UUID sectionId) {
        return timetables.published(termId, sectionId);
    }

    @PostMapping("/timetables")
    @ResponseStatus(HttpStatus.CREATED)
    public VersionDetail create(@Valid @RequestBody NewVersionRequest body) {
        return timetables.createVersion(body);
    }

    @GetMapping("/timetables/{id}")
    public VersionDetail get(@PathVariable UUID id) {
        return timetables.detail(id);
    }

    @PutMapping("/timetables/{id}/entries")
    public VersionDetail setEntry(@PathVariable UUID id, @Valid @RequestBody EntryRequest body) {
        return timetables.setEntry(id, body);
    }

    @DeleteMapping("/timetables/{id}/entries/{entryId}")
    public VersionDetail removeEntry(@PathVariable UUID id, @PathVariable UUID entryId) {
        return timetables.removeEntry(id, entryId);
    }

    @PostMapping("/timetables/{id}/publish")
    public VersionDetail publish(@PathVariable UUID id) {
        return timetables.publish(id);
    }

    @DeleteMapping("/timetables/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(@PathVariable UUID id) {
        timetables.discard(id);
    }

    @GetMapping("/sessions")
    public List<SessionView> sessions(@RequestParam(required = false) UUID sectionId, @RequestParam(required = false) UUID staffId,
                                      @RequestParam(required = false) UUID roomId, @RequestParam(defaultValue = "false") boolean mine,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return sessions.list(sectionId, staffId, roomId, mine, from, to);
    }

    @GetMapping("/sessions/{id}")
    public SessionView session(@PathVariable UUID id) {
        return sessions.get(id);
    }

    @PostMapping("/sessions/{id}/cancel")
    public SessionView cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest body) {
        return sessions.cancel(id, body.reason());
    }

    @PostMapping("/sessions/{id}/reschedule")
    public SessionView reschedule(@PathVariable UUID id, @Valid @RequestBody RescheduleRequest body) {
        return sessions.reschedule(id, body);
    }

    @PostMapping("/sessions/extra")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionView extra(@Valid @RequestBody ExtraSessionRequest body) {
        return sessions.extra(body);
    }

    @GetMapping("/sessions/swaps")
    public List<SwapView> swaps() {
        return sessions.mySwaps();
    }

    @PostMapping("/sessions/swaps")
    @ResponseStatus(HttpStatus.CREATED)
    public SwapView requestSwap(@Valid @RequestBody SwapRequest body) {
        return sessions.requestSwap(body);
    }

    @PostMapping("/sessions/swaps/{id}/accept")
    public SwapView acceptSwap(@PathVariable UUID id) {
        return sessions.respondSwap(id, true);
    }

    @PostMapping("/sessions/swaps/{id}/decline")
    public SwapView declineSwap(@PathVariable UUID id) {
        return sessions.respondSwap(id, false);
    }

    @PostMapping("/sessions/swaps/{id}/cancel")
    public SwapView cancelSwap(@PathVariable UUID id) {
        return sessions.cancelSwap(id);
    }
}
