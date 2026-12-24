ALTER TABLE booking
    ADD COLUMN checkout_time DATETIME NULL COMMENT '本人提前离开时间，正常到期完成时为空';
