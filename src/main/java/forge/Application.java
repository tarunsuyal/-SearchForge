package forge;

import static forge.Engine.*;

import java.util.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
public class Application {
  public static void main(String[] args) {
    var app = new SpringApplication(Application.class);
    app.setDefaultProperties(
        Map.of(
            "server.address",
            "127.0.0.1",
            "server.port",
            "8090",
            "server.servlet.encoding.charset",
            "UTF-8",
            "spring.servlet.multipart.max-request-size",
            "6MB",
            "spring.servlet.multipart.max-file-size",
            "256KB",
            "spring.web.resources.static-locations",
            "classpath:/static/,file:./public/"));
    app.run(args);
  }
}

@RestController
@ConditionalOnProperty(name = "role", havingValue = "worker")
class Worker {
  volatile Index index;

  @GetMapping("/health")
  String health() {
    return "up";
  }

  @PostMapping("/index")
  synchronized void install(@RequestBody Batch b) {
    if (index == null || !index.version.equals(b.version())) index = new Index(b);
  }

  @PostMapping("/rank")
  List<Hit> rank(@RequestBody Query q) {
    var snapshot = index;
    if (snapshot == null || !snapshot.version.equals(q.version()))
      throw new ResponseStatusException(HttpStatus.CONFLICT);
    return snapshot.search(q);
  }
}
