package edu.fudan.campus.reservation.service;

import edu.fudan.campus.common.space.Space;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.RoomMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;

@Service
public class RoomProjection {
    private final JdbcTemplate db;
    private final RoomMapper rooms;
    private final DirectoryClient client;
    private final TransactionTemplate tx;
    private final ReservationService reservations;

    public RoomProjection(JdbcTemplate db, RoomMapper rooms, DirectoryClient client, TransactionTemplate tx,
                          ReservationService reservations) {
        this.db = db;
        this.rooms = rooms;
        this.client = client;
        this.tx = tx;
        this.reservations = reservations;
    }

    public void refresh() {
        boolean first = !db.queryForObject("SELECT initialized FROM projection_state WHERE id=1", Boolean.class);
        var old = first ? rooms.selectList(null).stream().map(this::snapshot).toList() : null;
        List<Space> directory = client.load(old);
        if (first && !old.isEmpty() && !directory.stream().map(Space::id).toList()
                .containsAll(old.stream().map(Space::id).toList())) {
            throw new org.springframework.web.client.RestClientException("公共目录缺少原教室记录");
        }
        tx.executeWithoutResult(status -> {
            if (first) db.queryForObject("SELECT initialized FROM projection_state WHERE id=1 FOR UPDATE", Boolean.class);
            for (Space s : directory) project(s);
            if (first && db.update("UPDATE projection_state SET initialized=true WHERE id=1 AND initialized=false") == 1
                    && old.isEmpty()) {
                db.update("""
                    INSERT IGNORE INTO seat(room_id,seat_no,has_power)
                    SELECT r.id,d.seat_no,d.has_power FROM demo_seat d JOIN room r ON r.name=d.room_name
                    """);
            }
        });
    }

    public Space snapshot(Room r) {
        return new Space(r.getId(), r.getName(), r.getBuilding(), r.getDepartment(), r.getOpenTime(),
                r.getCloseTime(), r.getStatus(), r.getDirectoryVersion());
    }

    public Room save(Space value) {
        Space saved = client.save(value);
        tx.executeWithoutResult(status -> project(saved));
        return rooms.selectById(saved.id());
    }

    private void project(Space s) {
        Room current = rooms.selectById(s.id());
        if (current != null && current.getDirectoryVersion() >= s.version()) return;
        if (current == null) {
            db.update("""
                INSERT INTO room(id,name,building,department,open_time,close_time,status,directory_version)
                VALUES(?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=room.id
                """, s.id(), s.name(), s.building(), s.department(), s.openTime(), s.closeTime(), s.status(), s.version());
        }
        int changed = db.update("""
            UPDATE room SET building=?,department=?,open_time=?,close_time=?,status=?,directory_version=?
            WHERE id=? AND directory_version<?
            """, s.building(), s.department(), s.openTime(), s.closeTime(), s.status(), s.version(), s.id(), s.version());
        if (changed == 1 && s.status() == 0)
            reservations.cancelFutureByRoom(s.id(), Booking.CANCEL_ROOM_DISABLED, NotificationOutbox.TYPE_ROOM_DISABLED_CANCELLED);
    }
}
