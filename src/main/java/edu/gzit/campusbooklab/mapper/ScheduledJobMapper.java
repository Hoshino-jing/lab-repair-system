package edu.gzit.campusbooklab.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.gzit.campusbooklab.entity.ScheduledJob;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ScheduledJobMapper extends BaseMapper<ScheduledJob> {
}
