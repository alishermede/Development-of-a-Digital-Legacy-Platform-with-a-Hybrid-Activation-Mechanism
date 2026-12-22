package kz.dlp.shared.system;

import kz.dlp.contract.api.SystemApi;
import kz.dlp.contract.model.Health;
import kz.dlp.contract.model.HealthClock;
import kz.dlp.shared.clock.BusinessClock;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.GitProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SystemController implements SystemApi {

    private final String version;
    private final BusinessClock businessClock;

    @Autowired
    SystemController(@Value("${dl.version}") String projectVersion, ObjectProvider<GitProperties> git,
            BusinessClock businessClock) {
        this(version(projectVersion, git.getIfAvailable()), businessClock);
    }

    SystemController(String version, BusinessClock businessClock) {
        this.version = version;
        this.businessClock = businessClock;
    }

    /** The short ID of the commit the jar was built from, or the project version for a build outside git. */
    static String version(String projectVersion, @Nullable GitProperties git) {
        String commit = git == null ? null : git.getShortCommitId();
        return commit == null ? projectVersion : commit;
    }

    @Override
    public ResponseEntity<Health> getHealth() {
        return ResponseEntity.ok(new Health(Health.StatusEnum.UP, version, new HealthClock(businessClock.demo())));
    }
}
