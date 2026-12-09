package com.daram.admin.management.domain;

public enum ProjectRole {
    OPERATOR,
    VIEWER;

    public boolean canWrite() {
        return this == OPERATOR;
    }
}
