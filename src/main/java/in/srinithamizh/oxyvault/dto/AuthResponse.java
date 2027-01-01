package in.srinithamizh.oxyvault.dto;

public record AuthResponse(@com.fasterxml.jackson.annotation.JsonIgnore String accessToken, SessionProfile profile) {
}
