package kz.dlp.shared.system;

import kz.dlp.contract.api.SystemApi;
import kz.dlp.contract.model.Health;
import kz.dlp.contract.model.HealthClock;
import kz.dlp.shared.clock.BusinessClock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SystemController implements SystemApi {

    private final String version;
    private final BusinessClock businessClock;

    SystemController(@Value("${dl.version}") String version, BusinessClock businessClock) {
        this.version = version;
        this.businessClock = businessClock;
    }

    @Override
    public ResponseEntity<Health> getHealth() {
        return ResponseEntity.ok(new Health(Health.StatusEnum.UP, version, new HealthClock(businessClock.demo())));
    }
}
