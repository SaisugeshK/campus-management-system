package com.college.exams;

import com.college.exams.ExamDtos.*;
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
@RequestMapping("/api/v1")
public class ExamController {

    private final ExamService exams;
    private final MarksService marks;

    public ExamController(ExamService exams, MarksService marks) {
        this.exams = exams;
        this.marks = marks;
    }

    @GetMapping("/exams/grade-rules")
    public List<GradeRuleView> gradeRules() {
        return exams.gradeRules();
    }

    @GetMapping("/exams")
    public List<ExamSummary> list(@RequestParam(required = false) UUID termId) {
        return exams.list(termId);
    }

    @PostMapping("/exams")
    @ResponseStatus(HttpStatus.CREATED)
    public ExamDetail create(@Valid @RequestBody ExamInput body) {
        return exams.create(body);
    }

    @GetMapping("/exams/{id}")
    public ExamDetail detail(@PathVariable UUID id) {
        return exams.detail(id);
    }

    @PostMapping("/exams/{id}/papers/generate")
    public ExamDetail generate(@PathVariable UUID id, @Valid @RequestBody(required = false) GenerateInput body) {
        return exams.generatePapers(id, body == null ? new GenerateInput(null, null) : body);
    }

    @PutMapping("/exams/{id}/papers/{paperId}")
    public ExamDetail schedulePaper(@PathVariable UUID id, @PathVariable UUID paperId, @Valid @RequestBody PaperScheduleInput body) {
        return exams.schedulePaper(id, paperId, body);
    }

    @DeleteMapping("/exams/{id}/papers/{paperId}")
    public ExamDetail removePaper(@PathVariable UUID id, @PathVariable UUID paperId) {
        return exams.removePaper(id, paperId);
    }

    @PostMapping("/exams/{id}/schedule")
    public ExamDetail schedule(@PathVariable UUID id) {
        return exams.schedule(id);
    }

    @PostMapping("/exams/{id}/eligibility/freeze")
    public ExamDetail freeze(@PathVariable UUID id) {
        return exams.freezeEligibility(id);
    }

    @GetMapping("/exams/{id}/eligibility")
    public List<EligibilityRow> eligibility(@PathVariable UUID id, @RequestParam(required = false) UUID paperId,
                                            @RequestParam(required = false) Boolean exceptionsOnly) {
        return exams.eligibility(id, paperId, exceptionsOnly);
    }

    @PostMapping("/exams/{id}/eligibility/{eligibilityId}/override")
    public EligibilityRow override(@PathVariable UUID id, @PathVariable UUID eligibilityId, @Valid @RequestBody OverrideInput body) {
        return exams.overrideEligibility(id, eligibilityId, body);
    }

    @PostMapping("/exams/{id}/hall-tickets")
    public ExamDetail hallTickets(@PathVariable UUID id) {
        return exams.issueHallTickets(id);
    }

    @PostMapping("/exams/{id}/open-marks")
    public ExamDetail openMarks(@PathVariable UUID id) {
        return exams.openMarksEntry(id);
    }

    @PostMapping("/exams/{id}/publish")
    public ExamDetail publish(@PathVariable UUID id) {
        return marks.publish(id);
    }

    @PostMapping("/exams/{id}/close")
    public ExamDetail close(@PathVariable UUID id) {
        return exams.close(id);
    }

    @GetMapping("/exams/{id}/stats")
    public List<PaperStats> stats(@PathVariable UUID id) {
        return marks.stats(id);
    }

    @GetMapping("/exams/{id}/revisions")
    public List<RevisionView> revisions(@PathVariable UUID id) {
        return marks.revisions(id);
    }

    @GetMapping("/hall-tickets/me")
    public List<HallTicketView> myHallTickets() {
        return exams.myHallTickets();
    }

    @GetMapping("/marks/papers")
    public List<PaperView> myPapers() {
        return marks.myPapers();
    }

    @GetMapping("/marks/papers/{paperId}")
    public MarkSheet sheet(@PathVariable UUID paperId) {
        return marks.sheet(paperId);
    }

    @PutMapping("/marks/papers/{paperId}")
    public MarkSheet save(@PathVariable UUID paperId, @Valid @RequestBody MarksInput body) {
        return marks.saveMarks(paperId, body);
    }

    @PostMapping("/marks/papers/{paperId}/submit")
    public MarkSheet submit(@PathVariable UUID paperId) {
        return marks.submit(paperId);
    }

    @PostMapping("/marks/papers/{paperId}/moderate")
    public MarkSheet moderate(@PathVariable UUID paperId, @Valid @RequestBody ModerationInput body) {
        return marks.moderate(paperId, body);
    }

    @PostMapping("/marks/papers/{paperId}/revisions")
    @ResponseStatus(HttpStatus.CREATED)
    public RevisionView revise(@PathVariable UUID paperId, @Valid @RequestBody RevisionInput body) {
        return marks.requestRevision(paperId, body);
    }

    @GetMapping("/results/me")
    public StudentResults myResults() {
        return marks.myResults();
    }

    @GetMapping("/results/students/{studentId}")
    public StudentResults studentResults(@PathVariable UUID studentId) {
        return marks.studentResults(studentId);
    }

    @PostMapping("/results/{resultId}/revaluation")
    @ResponseStatus(HttpStatus.CREATED)
    public RevaluationView requestRevaluation(@PathVariable UUID resultId, @Valid @RequestBody RevaluationInput body) {
        return marks.requestRevaluation(resultId, body);
    }

    @GetMapping("/revaluations")
    public List<RevaluationView> revaluations(@RequestParam(required = false) String status) {
        return marks.revaluations(status);
    }

    @PostMapping("/revaluations/{id}/decision")
    public RevaluationView decide(@PathVariable UUID id, @Valid @RequestBody RevaluationDecision body) {
        return marks.decideRevaluation(id, body);
    }
}
