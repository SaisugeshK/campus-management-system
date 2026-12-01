package com.college.shared.web;

import com.college.shared.error.ApiException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Set;

/** Builds pageables from request parameters, allowing only allowlisted sort properties. */
public final class Paging {

    public static final int MAX_SIZE = 100;

    private Paging() {
    }

    public static Pageable of(Integer page, Integer size, String sort, Set<String> allowedSorts, Sort defaultSort) {
        int p = page == null || page < 0 ? 0 : page;
        int s = size == null || size <= 0 ? 20 : Math.min(size, MAX_SIZE);
        Sort order = defaultSort == null ? Sort.unsorted() : defaultSort;
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.split(",");
            String prop = parts[0].trim();
            if (!allowedSorts.contains(prop)) {
                throw ApiException.badRequest("invalid_sort", "Sorting by '" + prop + "' is not allowed");
            }
            Sort.Direction dir = parts.length > 1 && parts[1].trim().equalsIgnoreCase("desc")
                    ? Sort.Direction.DESC : Sort.Direction.ASC;
            order = Sort.by(dir, prop);
        }
        return PageRequest.of(p, s, order);
    }

    /** Escapes a free-text search term for a LIKE pattern using {@code escape '!'}; null when blank. */
    public static String like(String q) {
        if (q == null || q.isBlank()) return null;
        String escaped = q.trim().toLowerCase().replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }
}
