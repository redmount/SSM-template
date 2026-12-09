package com.redmount.template.repo;

import org.apache.ibatis.annotations.CacheNamespace;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@CacheNamespace
public interface ClazzModelRepo {
    Integer getStudentsCountByClassPk(String classPk);

    /**
     * 一次查出多个班级的学生人数
     *
     * @param pks 班级主键
     * @return 每行 {@code clazzPk} 与 {@code studentsCount}
     */
    List<Map<String, Object>> countStudentsByPks(@Param("pks") List<String> pks);
}