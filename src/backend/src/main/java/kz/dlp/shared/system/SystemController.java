package kz.dlp.shared.system;

import kz.dlp.contract.api.SystemApi;
import kz.dlp.contract.model.Health;
import kz.dlp.contract.model.HealthClock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SystemController implements SystemApi {

    private final String version;

    SystemController(@Value("${dl.version}") String version) {
        this.version = version;
    }

    @Override
    public ResponseEntity<Health> getHealth() {
        // clock.demo becomes true when the demo business clock exists (ADR 0003).
        return ResponseEntity.ok(new Health(Health.StatusEnum.UP, version, new HealthClock(false)));
    }
}
