package edu.fudan.campus.classroom.space;

import edu.fudan.campus.common.exception.*;
import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.common.space.Space;
import org.springframework.jdbc.core.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.LocalTime;
import java.util.List;

@RestController
@RequestMapping("/internal/spaces")
public class SpaceDirectory {
    private final JdbcTemplate db;
    private static final RowMapper<Space> ROW = (rs, n) -> new Space(rs.getLong("id"), rs.getString("name"),
            rs.getString("building"), rs.getString("department"), rs.getObject("open_time", LocalTime.class),
            rs.getObject("close_time", LocalTime.class), rs.getInt("status"), rs.getLong("version"));

    public SpaceDirectory(JdbcTemplate db) { this.db = db; }

    @PostMapping("/bootstrap")
    @Transactional
    public ApiResponse<List<Space>> bootstrap(@RequestBody List<Space> legacy) {
        if (!db.queryForObject("SELECT initialized FROM directory_state WHERE id=1 FOR UPDATE", Boolean.class)) {
            if (legacy.isEmpty()) db.update("INSERT INTO space_directory SELECT * FROM space_template");
            for (Space room : legacy) {
                if (room.id() == null || room.id() <= 0) throw new BusinessException(CommonErrorCode.BAD_REQUEST);
                insert(room.id(), room, room.status());
            }
            db.update("UPDATE directory_state SET initialized=true WHERE id=1");
        }
        return list();
    }

    @GetMapping
    public ApiResponse<List<Space>> list() {
        return ApiResponse.ok(db.query("SELECT * FROM space_directory ORDER BY id", ROW));
    }

    public Space get(long id) {
        return db.query("SELECT * FROM space_directory WHERE id=?", ROW, id).stream().findFirst()
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
    }

    @PostMapping
    @Transactional
    public ApiResponse<Space> create(@RequestBody Space space) {
        if (!db.queryForObject("SELECT initialized FROM directory_state WHERE id=1", Boolean.class))
            throw new BusinessException(CommonErrorCode.CONFLICT, "目录尚未初始化");
        insert(null, space, 1);
        return ApiResponse.ok(get(db.queryForObject("SELECT LAST_INSERT_ID()", Long.class)));
    }

    private void insert(Long id, Space s, int status) {
        db.update("""
                INSERT INTO space_directory(id,name,building,department,open_time,close_time,status)
                VALUES(?,?,?,?,?,?,?)
                """, id, s.name(), s.building(), s.department(), s.openTime(), s.closeTime(), status);
    }

    @PutMapping("/{id}")
    @Transactional
    public ApiResponse<Space> update(@PathVariable long id, @RequestBody Space s) {
        if (!Long.valueOf(id).equals(s.id())) throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        if (db.update("""
                UPDATE space_directory SET building=?,department=?,open_time=?,close_time=?,status=?,version=version+1
                WHERE id=? AND version=? AND name=?
                """, s.building(), s.department(), s.openTime(), s.closeTime(), s.status(), id, s.version(), s.name()) != 1)
            throw new BusinessException(CommonErrorCode.CONFLICT, "教室已变更，请刷新");
        return ApiResponse.ok(get(id));
    }
}
