package com.college.staff;

import com.college.shared.audit.AuditService;
import com.college.shared.error.ApiException;
import com.college.shared.lookup.Lookups;
import com.college.shared.security.CurrentUser;
import com.college.staff.StaffDtos.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Recruitment pipeline: openings and candidates through to hiring (which creates an onboarding staff record). */
@Service
@Transactional
public class RecruitmentService {

    private static final Map<String, List<String>> TRANSITIONS = Map.of(
            "APPLIED", List.of("SHORTLISTED", "REJECTED", "WITHDRAWN"),
            "SHORTLISTED", List.of("INTERVIEW", "REJECTED", "WITHDRAWN"),
            "INTERVIEW", List.of("OFFERED", "REJECTED", "WITHDRAWN"),
            "OFFERED", List.of("HIRED", "REJECTED", "WITHDRAWN"));

    private final JobOpeningRepository openings;
    private final JobCandidateRepository candidates;
    private final StaffService staffService;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final Lookups lookups;

    public RecruitmentService(JobOpeningRepository openings, JobCandidateRepository candidates, StaffService staffService,
                              CurrentUser currentUser, AuditService audit, Lookups lookups) {
        this.openings = openings;
        this.candidates = candidates;
        this.staffService = staffService;
        this.currentUser = currentUser;
        this.audit = audit;
        this.lookups = lookups;
    }

    @Transactional(readOnly = true)
    public List<OpeningView> list() {
        currentUser.require("staff.recruitment");
        List<JobOpening> all = openings.findAllByOrderByCreatedAtDesc();
        Map<UUID, String> depts = lookups.departments(all.stream().map(JobOpening::getDepartmentId).toList());
        return all.stream().map(o -> view(o, depts.get(o.getDepartmentId()))).toList();
    }

    private OpeningView view(JobOpening o, String dept) {
        List<JobCandidate> cs = candidates.findByOpeningIdOrderByCreatedAtAsc(o.getId());
        return new OpeningView(o.getId(), o.getTitle(), o.getDepartmentId(), dept, o.getStaffType(), o.getPositions(),
                o.getDescription(), o.getStatus(), o.getClosesOn(), cs.size(), cs.stream().filter(c -> "HIRED".equals(c.getStage())).count(),
                o.getVersion());
    }

    public OpeningView save(UUID id, OpeningRequest req) {
        currentUser.require("staff.recruitment");
        JobOpening o = id == null ? new JobOpening() : openings.findById(id).orElseThrow(() -> ApiException.notFound("Opening"));
        o.setTitle(req.title().trim());
        o.setDepartmentId(req.departmentId());
        o.setStaffType(req.staffType());
        o.setPositions(req.positions());
        o.setDescription(req.description());
        if (req.status() != null) o.setStatus(req.status());
        o.setClosesOn(req.closesOn());
        o = openings.save(o);
        audit.record(id == null ? "recruitment.opening_create" : "recruitment.opening_update", "JobOpening", o.getId(), o.getTitle());
        return view(o, lookups.departments(List.of(o.getDepartmentId())).get(o.getDepartmentId()));
    }

    @Transactional(readOnly = true)
    public List<CandidateView> candidates(UUID openingId) {
        currentUser.require("staff.recruitment");
        return candidates.findByOpeningIdOrderByCreatedAtAsc(openingId).stream().map(RecruitmentService::view).toList();
    }

    public CandidateView addCandidate(UUID openingId, CandidateRequest req) {
        currentUser.require("staff.recruitment");
        JobOpening o = openings.findById(openingId).orElseThrow(() -> ApiException.notFound("Opening"));
        if (!"OPEN".equals(o.getStatus())) throw ApiException.rule("opening_closed", "This opening is not accepting candidates");
        JobCandidate c = new JobCandidate();
        c.setOpeningId(openingId);
        c.setFullName(req.fullName().trim());
        c.setEmail(req.email().trim().toLowerCase());
        c.setPhone(req.phone());
        c.setNotes(req.notes());
        try {
            c = candidates.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("duplicate_candidate", "This candidate already applied for the opening");
        }
        audit.record("recruitment.candidate_add", "JobCandidate", c.getId(), c.getFullName());
        return view(c);
    }

    public CandidateView move(UUID candidateId, CandidateStageRequest req) {
        currentUser.require("staff.recruitment");
        JobCandidate c = candidates.findById(candidateId).orElseThrow(() -> ApiException.notFound("Candidate"));
        if (!TRANSITIONS.getOrDefault(c.getStage(), List.of()).contains(req.stage())) {
            throw ApiException.rule("invalid_transition", "Cannot move from " + c.getStage() + " to " + req.stage());
        }
        JobOpening o = openings.findById(c.getOpeningId()).orElseThrow();
        if ("HIRED".equals(req.stage())) {
            long hired = candidates.findByOpeningIdOrderByCreatedAtAsc(o.getId()).stream().filter(x -> "HIRED".equals(x.getStage())).count();
            if (hired >= o.getPositions()) throw ApiException.rule("positions_filled", "All positions for this opening are filled");
            StaffDetail created = staffService.create(new StaffRequest(c.getFullName(), c.getEmail(), c.getPhone(), o.getStaffType(),
                    req.designation() == null ? o.getTitle() : req.designation(), o.getDepartmentId(),
                    req.joiningDate() == null ? LocalDate.now() : req.joiningDate(), null, null, null, null, true, null));
            c.setStaffId(created.staff().id());
        }
        c.setStage(req.stage());
        if (req.notes() != null) c.setNotes(req.notes());
        if (req.interviewAt() != null) c.setInterviewAt(req.interviewAt());
        candidates.save(c);
        audit.record("recruitment.candidate_stage", "JobCandidate", c.getId(), c.getFullName() + " → " + req.stage());
        return view(c);
    }

    private static CandidateView view(JobCandidate c) {
        return new CandidateView(c.getId(), c.getOpeningId(), c.getFullName(), c.getEmail(), c.getPhone(), c.getStage(),
                c.getNotes(), c.getInterviewAt(), c.getStaffId(), c.getVersion());
    }
}
