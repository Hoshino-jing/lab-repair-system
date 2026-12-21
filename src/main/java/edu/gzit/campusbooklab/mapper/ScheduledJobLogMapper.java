package edu.gzit.campusbooklab.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.gzit.campusbooklab.entity.ScheduledJobLog;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ScheduledJobLogMapper extends BaseMapper<ScheduledJobLog> {
}
