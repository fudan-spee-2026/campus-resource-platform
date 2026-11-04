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

-- 系统参数（任务书"参数可调"；管理员可经 PUT /configs/{key} 调整）
INSERT IGNORE INTO system_config (config_key, config_value, description)
VALUES ('booking.max-hours', '4', '单次预约小时上限（任务书附件1）'),
       ('remind.before-start-minutes', '15', '预约开始前提醒分钟数'),
       ('remind.after-start-minutes', '10', '开始后未签到二次提醒分钟数'),
       ('noshow.cancel-after-minutes', '15', '开始后未签到自动取消窗口（分钟）'),
       ('checkin.code-rotate-seconds', '300', '签到码轮换周期（秒）'),
       ('checkin.pre-window-minutes', '60', '签到允许提前的窗口（分钟）');
