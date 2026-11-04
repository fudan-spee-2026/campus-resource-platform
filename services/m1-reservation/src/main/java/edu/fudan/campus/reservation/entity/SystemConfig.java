package edu.fudan.campus.reservation.entity;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 系统参数，表 system_config（V3）。任务书"参数可调"落点。 */
@TableName("system_config")
public class SystemConfig {

    public static final String KEY_MAX_HOURS = "booking.max-hours";
    public static final String KEY_REMIND_BEFORE = "remind.before-start-minutes";
    public static final String KEY_REMIND_AFTER = "remind.after-start-minutes";
    public static final String KEY_NOSHOW_CANCEL = "noshow.cancel-after-minutes";
    public static final String KEY_CODE_ROTATE = "checkin.code-rotate-seconds";
    public static final String KEY_CHECKIN_PRE_WINDOW = "checkin.pre-window-minutes";

    @TableId
    private String configKey;
    private String configValue;
    private String description;
    @com.baomidou.mybatisplus.annotation.TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime updatedAt;

    public String getConfigKey() { return configKey; }
    public void setConfigKey(String configKey) { this.configKey = configKey; }
    public String getConfigValue() { return configValue; }
    public void setConfigValue(String configValue) { this.configValue = configValue; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
