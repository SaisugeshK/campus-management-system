package com.college.organization;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    public record CollegeView(UUID id, String code, String name, String timezone, String currency, String address,
                              String email, String phone, Long version) {
        static CollegeView of(College c) {
            return new CollegeView(c.getId(), c.getCode(), c.getName(), c.getTimezone(), c.getCurrency(), c.getAddress(),
                    c.getEmail(), c.getPhone(), c.getVersion());
        }
    }

    public record CollegeUpdate(@NotBlank @Size(max = 200) String name, @NotBlank @Size(max = 64) String timezone,
                                @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency, @Size(max = 500) String address,
                                @Email @Size(max = 254) String email, @Size(max = 32) String phone) {
    }

    public record CampusView(UUID id, String code, String name, String address, boolean active, Long version) {
        static CampusView of(Campus c) {
            return new CampusView(c.getId(), c.getCode(), c.getName(), c.getAddress(), c.isActive(), c.getVersion());
        }
    }

    public record CampusRequest(@NotBlank @Size(max = 32) String code, @NotBlank @Size(max = 200) String name,
                                @Size(max = 500) String address, Boolean active) {
    }

    public record DepartmentView(UUID id, String code, String name, String kind, UUID campusId, boolean active, Long version) {
        static DepartmentView of(Department d) {
            return new DepartmentView(d.getId(), d.getCode(), d.getName(), d.getKind(), d.getCampusId(), d.isActive(), d.getVersion());
        }
    }

    public record DepartmentRequest(@NotBlank @Size(max = 32) String code, @NotBlank @Size(max = 200) String name,
                                    @Pattern(regexp = "ACADEMIC|ADMINISTRATIVE") String kind, UUID campusId, Boolean active) {
    }

    public record AcademicYearView(UUID id, String name, LocalDate startDate, LocalDate endDate, boolean current, Long version) {
        static AcademicYearView of(AcademicYear y) {
            return new AcademicYearView(y.getId(), y.getName(), y.getStartDate(), y.getEndDate(), y.isCurrent(), y.getVersion());
        }
    }

    public record AcademicYearRequest(@NotBlank @Size(max = 32) String name, @NotNull LocalDate startDate,
                                      @NotNull LocalDate endDate, Boolean current) {
    }

    public record TermView(UUID id, UUID academicYearId, String name, String termType, LocalDate startDate,
                           LocalDate endDate, String status, Long version) {
        static TermView of(Term t) {
            return new TermView(t.getId(), t.getAcademicYearId(), t.getName(), t.getTermType(), t.getStartDate(),
                    t.getEndDate(), t.getStatus(), t.getVersion());
        }
    }

    public record TermRequest(@NotNull UUID academicYearId, @NotBlank @Size(max = 64) String name,
                              @Pattern(regexp = "ODD|EVEN|SUMMER") String termType, @NotNull LocalDate startDate,
                              @NotNull LocalDate endDate, @Pattern(regexp = "PLANNED|ACTIVE|CLOSED") String status) {
    }

    public record ProgramView(UUID id, UUID departmentId, String code, String name, String level, int durationTerms,
                              int totalCredits, boolean active, Long version) {
        static ProgramView of(Program p) {
            return new ProgramView(p.getId(), p.getDepartmentId(), p.getCode(), p.getName(), p.getLevel(),
                    p.getDurationTerms(), p.getTotalCredits(), p.isActive(), p.getVersion());
        }
    }

    public record ProgramRequest(@NotNull UUID departmentId, @NotBlank @Size(max = 32) String code,
                                 @NotBlank @Size(max = 200) String name, @Pattern(regexp = "UG|PG|DIPLOMA|PHD") String level,
                                 @Min(1) @Max(16) int durationTerms, @Min(1) @Max(1000) int totalCredits, Boolean active) {
    }

    public record BatchView(UUID id, UUID programId, String name, int startYear, int endYear, int currentTermNo,
                            String status, Long version, String label) {
        static BatchView of(Batch b) {
            return new BatchView(b.getId(), b.getProgramId(), b.getName(), b.getStartYear(), b.getEndYear(),
                    b.getCurrentTermNo(), b.getStatus(), b.getVersion(), null);
        }

        /** Same batch with a readable label such as "BTECH-CSE 2025-2029". */
        public BatchView withLabel(String l) {
            return new BatchView(id, programId, name, startYear, endYear, currentTermNo, status, version, l);
        }
    }

    public record BatchRequest(@NotNull UUID programId, @NotBlank @Size(max = 64) String name,
                               @Min(1990) @Max(2200) int startYear, @Min(1990) @Max(2200) int endYear,
                               @Min(1) @Max(16) Integer currentTermNo, @Pattern(regexp = "ACTIVE|GRADUATED|ARCHIVED") String status) {
    }

    public record SectionView(UUID id, UUID batchId, String name, int capacity, Long version, String label) {
        static SectionView of(Section s) {
            return new SectionView(s.getId(), s.getBatchId(), s.getName(), s.getCapacity(), s.getVersion(), null);
        }

        /** Same section with a readable label such as "BTECH-CSE 2025-2029 - A". */
        public SectionView withLabel(String l) {
            return new SectionView(id, batchId, name, capacity, version, l);
        }
    }

    public record SectionRequest(@NotNull UUID batchId, @NotBlank @Size(max = 16) String name,
                                 @Min(1) @Max(1000) int capacity) {
    }

    public record RoomView(UUID id, UUID campusId, String code, String name, String roomType, int capacity,
                           boolean bookable, boolean active, Long version) {
        static RoomView of(Room r) {
            return new RoomView(r.getId(), r.getCampusId(), r.getCode(), r.getName(), r.getRoomType(), r.getCapacity(),
                    r.isBookable(), r.isActive(), r.getVersion());
        }
    }

    public record RoomRequest(@NotNull UUID campusId, @NotBlank @Size(max = 32) String code,
                              @NotBlank @Size(max = 200) String name,
                              @Pattern(regexp = "CLASSROOM|LAB|AUDITORIUM|SEMINAR_HALL|OFFICE|OTHER") String roomType,
                              @Min(1) @Max(10000) int capacity, Boolean bookable, Boolean active) {
    }

    public record CalendarDayView(UUID id, LocalDate day, String dayType, String title, UUID campusId) {
        static CalendarDayView of(CalendarDay c) {
            return new CalendarDayView(c.getId(), c.getDay(), c.getDayType(), c.getTitle(), c.getCampusId());
        }
    }

    public record CalendarDayRequest(@NotNull LocalDate day,
                                     @NotBlank @Pattern(regexp = "HOLIDAY|EXAM|EVENT|WORKING_SATURDAY") String dayType,
                                     @NotBlank @Size(max = 200) String title, UUID campusId) {
    }
}
