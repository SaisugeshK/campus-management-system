package com.college.library;

import com.college.library.LibraryService.*;
import jakarta.validation.Valid;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/library")
public class LibraryController {

    private final LibraryService service;

    public LibraryController(LibraryService service) {
        this.service = service;
    }

    @GetMapping("/titles")
    public List<Title> search(@RequestParam(required = false) String q) {
        return service.search(q);
    }

    @PostMapping("/titles")
    @ResponseStatus(HttpStatus.CREATED)
    public Title create(@Valid @RequestBody TitleInput body) {
        return service.saveTitle(null, body);
    }

    @GetMapping("/titles/{id}")
    public Title title(@PathVariable UUID id) {
        return service.titleDetail(id);
    }

    @PutMapping("/titles/{id}")
    public Title update(@PathVariable UUID id, @Valid @RequestBody TitleInput body) {
        return service.saveTitle(id, body);
    }

    @PostMapping("/titles/{id}/copies")
    public Title addCopies(@PathVariable UUID id, @Valid @RequestBody CopiesInput body) {
        return service.addCopies(id, body);
    }

    @PostMapping("/titles/{id}/reserve")
    @ResponseStatus(HttpStatus.CREATED)
    public Reservation reserve(@PathVariable UUID id) {
        return service.reserve(id);
    }

    @PostMapping("/loans")
    @ResponseStatus(HttpStatus.CREATED)
    public Loan issue(@Valid @RequestBody IssueInput body) {
        return service.issue(body);
    }

    @PostMapping("/returns")
    public Loan returnCopy(@Valid @RequestBody ReturnInput body) {
        return service.returnCopy(body);
    }

    @PostMapping("/loans/{id}/renew")
    public Loan renew(@PathVariable UUID id) {
        return service.renew(id);
    }

    @GetMapping("/loans/mine")
    public List<Loan> myLoans() {
        return service.myLoans();
    }

    @GetMapping("/loans")
    public List<Loan> loans(@RequestParam(defaultValue = "false") boolean overdueOnly, @RequestParam(required = false) UUID borrowerId) {
        return service.loans(overdueOnly, borrowerId);
    }

    @GetMapping("/reservations/mine")
    public List<Reservation> myReservations() {
        return service.myReservations();
    }

    @DeleteMapping("/reservations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelReservation(@PathVariable UUID id) {
        service.cancelReservation(id);
    }
}
