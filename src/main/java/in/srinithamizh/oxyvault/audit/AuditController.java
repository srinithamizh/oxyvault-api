package in.srinithamizh.oxyvault.audit;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class AuditController {
    private final AuditRepository entries;

    @GetMapping("/audit-logs")
    public Page<AuditEntry> list(@AuthenticationPrincipal UserPrincipal user,
                                 @RequestParam(required = false) AuditEntry.Area area,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        var request = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "occurredAt", "id"));
        return area == null ? entries.findByOwnerId(user.getId(), request)
                : entries.findByOwnerIdAndArea(user.getId(), area, request);
    }
}
