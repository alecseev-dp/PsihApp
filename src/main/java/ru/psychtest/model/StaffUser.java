package ru.psychtest.model;

import java.util.Set;

public record StaffUser(long id, String fullName, Set<String> roles) {
    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
