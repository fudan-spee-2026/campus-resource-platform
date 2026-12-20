INSERT IGNORE INTO demo_seat VALUES
('HGX204','001',1),('HGX204','002',1),('HGX204','003',0),('HGX204','004',0),
('HGX206','001',1),('HGX206','002',0);

-- 系统参数（任务书"参数可调"；管理员可经 PUT /configs/{key} 调整）
INSERT IGNORE INTO system_config (config_key, config_value, description)
VALUES ('booking.max-hours', '4', '单次预约小时上限（任务书附件1）'),
       ('remind.before-start-minutes', '15', '预约开始前提醒分钟数'),
       ('remind.after-start-minutes', '10', '开始后未签到二次提醒分钟数'),
       ('noshow.cancel-after-minutes', '15', '开始后未签到自动取消窗口（分钟）'),
       ('checkin.code-rotate-seconds', '300', '签到码轮换周期（秒）'),
       ('checkin.pre-window-minutes', '60', '签到允许提前的窗口（分钟）');
