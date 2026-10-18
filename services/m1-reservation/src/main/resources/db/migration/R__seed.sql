-- M1 演示种子数据（幂等：INSERT IGNORE 依赖唯一键重复执行不生效；与业务数据分离）
INSERT IGNORE INTO room (name, building, department, open_time, close_time)
VALUES ('HGX204', 'HGX', '', '08:00:00', '22:00:00'),
       ('HGX206', 'HGX', '', '08:00:00', '22:00:00'),
       ('文科图书馆302', '文科图书馆', '中文系', '09:00:00', '21:00:00');

INSERT IGNORE INTO seat (room_id, seat_no, has_power)
SELECT r.id, s.seat_no, s.has_power
FROM room r
         JOIN (SELECT 'HGX204' AS room_name, '001' AS seat_no, 1 AS has_power
               UNION ALL SELECT 'HGX204', '002', 1
               UNION ALL SELECT 'HGX204', '003', 0
               UNION ALL SELECT 'HGX204', '004', 0
               UNION ALL SELECT 'HGX206', '001', 1
               UNION ALL SELECT 'HGX206', '002', 0) s
              ON s.room_name = r.name;
