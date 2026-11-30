package com.college.mentoring;

import com.college.mentoring.MentoringService.*;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/mentoring")
public class MentoringController {

    private final MentoringService service;

    public MentoringController(MentoringService service) {
        this.service = service;
    }

    @GetMapping("/mentees")
    public List<MenteeRow> mentees(@RequestParam(required = false) UUID departmentId) {
        return service.mentees(departmentId);
    }

    @GetMapping("/me")
    public MyMentoring mine() {
        return service.mine();
    }

    @GetMapping("/students/{studentId}")
    public MenteeDetail detail(@PathVariable UUID studentId) {
        return service.detail(studentId);
    }

    @PostMapping("/students/{studentId}/meetings")
    public MenteeDetail meeting(@PathVariable UUID studentId, @Valid @RequestBody MeetingInput body) {
        return service.recordMeeting(studentId, body);
    }

    @PutMapping("/meetings/{id}/follow-up")
    public MenteeDetail followUp(@PathVariable UUID id, @Valid @RequestBody FollowUpInput body) {
        return service.updateFollowUp(id, body);
    }

    @PostMapping("/students/{studentId}/counselling")
    public MenteeDetail counselling(@PathVariable UUID studentId, @Valid @RequestBody CounsellingInput body) {
        return service.addCounsellingNote(studentId, body);
    }
}
