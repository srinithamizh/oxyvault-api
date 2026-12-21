package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.TransactionImporter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;

@RestController
@RequiredArgsConstructor
public class TransactionImportController {
    private static final int MAX_BYTES = 256 * 1024;
    private final ObjectMapper mapper;
    private final TransactionImporter importer;

    @PostMapping(value = "/transactions/import", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public void save(@AuthenticationPrincipal UserPrincipal principal, InputStream body) throws IOException {
        // Bound chunked requests too. Only accept normalized JSON, never spreadsheet archives.
        byte[] bytes = body.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.valueOf(413), "Import too large.");
        TransactionImporter.Batch batch;
        try {
            batch = mapper.readerFor(TransactionImporter.Batch.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(bytes);
        } catch (JacksonException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid transaction batch.");
        }
        importer.save(principal.getId(), batch);
    }
}
