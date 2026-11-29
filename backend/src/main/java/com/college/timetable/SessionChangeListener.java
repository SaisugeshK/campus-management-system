package com.college.timetable;

/** Lets other modules react to schedule changes (e.g. coverage released when a class is cancelled). */
public interface SessionChangeListener {

    default void onCancelled(TeachingSession session) {
    }

    default void onRescheduled(TeachingSession original, TeachingSession replacement) {
    }
}
