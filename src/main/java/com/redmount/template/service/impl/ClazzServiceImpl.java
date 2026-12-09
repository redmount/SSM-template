package com.redmount.template.service.impl;

import com.mybatisflex.core.query.QueryWrapper;
import com.redmount.template.core.AbstractModelService;
import com.redmount.template.core.RelationLoadContext;
import com.redmount.template.model.ClazzModel;
import com.redmount.template.repo.ClazzModelRepo;
import com.redmount.template.service.ClazzService;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ClazzServiceImpl extends AbstractModelService<ClazzModel> implements ClazzService {
    @Resource
    ClazzModelRepo repo;

    @Override
    public ClazzModel getAutomatically(String pk, String relations) {
        ClazzModel clazzModel = super.getAutomatically(pk, relations);
        if (clazzModel == null) {
            return null;
        }
        fillStudentsCount(clazzModel, repo.getStudentsCountByClassPk(clazzModel.getPk()));
        return clazzModel;
    }

    /**
     * 班级被当作子实体装载出来时(比如 /student?relations=clazz), 一并补上人数与是否大班
     *
     * @param condition 关系推导出的查询条件
     * @param context   装载现场
     * @return 补齐派生字段的班级列表
     */
    @Override
    public List<ClazzModel> listForRelationLoad(QueryWrapper condition, RelationLoadContext context) {
        List<ClazzModel> clazzList = super.listForRelationLoad(condition, context);
        if (clazzList.isEmpty()) {
            return clazzList;
        }
        List<String> pks = clazzList.stream().map(ClazzModel::getPk).toList();
        Map<String, Integer> countByPk = new HashMap<>();
        for (Map<String, Object> row : repo.countStudentsByPks(pks)) {
            Object pk = row.get("clazzPk");
            Object count = row.get("studentsCount");
            if (pk != null && count != null) {
                countByPk.put(pk.toString(), ((Number) count).intValue());
            }
        }
        for (ClazzModel clazz : clazzList) {
            fillStudentsCount(clazz, countByPk.getOrDefault(clazz.getPk(), 0));
        }
        return clazzList;
    }

    private void fillStudentsCount(ClazzModel clazz, Integer studentsCount) {
        int count = studentsCount == null ? 0 : studentsCount;
        clazz.setStudentsCount(count);
        clazz.setIsBig(count > 0);
    }
}