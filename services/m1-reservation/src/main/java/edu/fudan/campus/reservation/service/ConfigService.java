package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.stereotype.Service;

import java.util.List;

/** 系统参数读取/调整（表 system_config）。 */

@Service
public class ConfigService {

    private final SystemConfigMapper configMapper;

    public ConfigService(SystemConfigMapper configMapper) {
        this.configMapper = configMapper;
    }

    public int getInt(String key, int defaultValue) {
        SystemConfig config = configMapper.selectById(key);
        if (config == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(config.getConfigValue().trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public List<SystemConfig> listAll() {
        return configMapper.selectList(null);
    }

    /** 更新参数值（管理员接口调用）。*/
    @org.springframework.transaction.annotation.Transactional
    public SystemConfig update(String key, String value) {
        configMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SystemConfig>()
                .orderByAsc(SystemConfig::getConfigKey).last("FOR UPDATE"));
        SystemConfig config = configMapper.selectById(key);
        if (config == null) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "未知参数：" + key);
        }
        try {
            int n = Integer.parseInt(value.trim());
            boolean valid = switch (key) {
                case SystemConfig.KEY_MAX_HOURS -> n >= 1 && n <= 24;
                case SystemConfig.KEY_CODE_ROTATE -> n >= 1 && n <= 86400;
                case SystemConfig.KEY_NOSHOW_CANCEL -> n > getInt(SystemConfig.KEY_REMIND_AFTER, 10) && n <= 1440;
                case SystemConfig.KEY_REMIND_AFTER -> n >= 0 && n < getInt(SystemConfig.KEY_NOSHOW_CANCEL, 15);
                default -> n >= 0 && n <= 1440;
            };
            if (!valid) throw new BusinessException(CommonErrorCode.BAD_REQUEST, "参数越界或提醒时间晚于取消时间");
        } catch (NumberFormatException e) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "参数值须为整数：" + value);
        }
        config.setConfigValue(value.trim());
        configMapper.updateById(config);
        return configMapper.selectById(key); // 回读 ON UPDATE 刷新的 updatedAt
    }
}
