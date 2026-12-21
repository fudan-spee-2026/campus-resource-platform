-- 旧版允许同人重叠预约。旧占用保留 NULL，由 booking 的有效预约预检覆盖，避免升级时丢单或唯一键冲突。
-- 新预约按小时写入用户 ID，跨教室并发由唯一键裁决。取消时随原占用一起释放。
ALTER TABLE seat_occupation
    ADD COLUMN user_id VARCHAR(64) NULL COMMENT '个人预约用户 ID，V6 前的占用为空',
    ADD UNIQUE KEY uk_occupation_user_slot (user_id, date, hour_slot);
