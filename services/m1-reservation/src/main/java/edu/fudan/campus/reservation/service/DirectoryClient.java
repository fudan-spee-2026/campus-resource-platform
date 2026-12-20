package edu.fudan.campus.reservation.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.common.security.CampusHttp;
import edu.fudan.campus.common.space.Space;
import org.springframework.stereotype.Component;
import java.util.List;
import static org.springframework.http.HttpMethod.*;

@Component
public class DirectoryClient {
    private final CampusHttp http;
    private final ObjectMapper json;

    public DirectoryClient(CampusHttp http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    public List<Space> load(List<Space> legacy) {
        var data = legacy == null ? http.call("m2", GET, "/internal/spaces", null)
                : http.call("m2", POST, "/internal/spaces/bootstrap", legacy);
        return List.of(json.convertValue(data, Space[].class));
    }

    public Space save(Space room) {
        var data = room.id() == null ? http.call("m2", POST, "/internal/spaces", room)
                : http.call("m2", PUT, "/internal/spaces/" + room.id(), room);
        return json.convertValue(data, Space.class);
    }
}
