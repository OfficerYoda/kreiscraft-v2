package de.kreiscraft.modules.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record WhitelistRequest(@JsonProperty("playerName") String playerName,
        @JsonProperty("requestedAt") String requestedAt, @JsonProperty("submissionId") String submissionId) {
}
