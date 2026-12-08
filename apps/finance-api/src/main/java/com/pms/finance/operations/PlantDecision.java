package com.pms.finance.operations;

/** The operations supervisor's answer to a request: approve or decline, with a note (required to decline). */
public record PlantDecision(boolean approve, String note) {
}
