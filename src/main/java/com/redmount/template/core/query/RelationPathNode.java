package com.redmount.template.core.query;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * relations 参数解析出来的关系路径树.
 * <p>
 * 支持两种写法和它们的混用:
 * <pre>
 * adviser                          # 只取一层
 * adviser.classes                  # 取到 adviser 之后再往下取它的 classes
 * adviser.classes,students         # 逗号分隔多条路径, 各走各的
 * </pre>
 * 同一个前缀只解析一次, 所以 {@code adviser.classes,adviser.students} 里的 adviser 只会查一遍.
 *
 * @author 朱峰
 */
public class RelationPathNode {

    /**
     * 本层的关系字段名
     */
    private final String field;

    /**
     * 下一层的关系字段, key 为字段名, 保持书写顺序
     */
    private final Map<String, RelationPathNode> children = new LinkedHashMap<>();

    private RelationPathNode(String field) {
        this.field = field;
    }

    /**
     * 解析 relations 字符串
     *
     * @param relations 逗号分隔的关系路径, 段之间用点连接
     * @return 第一层的节点映射, 入参为空时返回空 Map
     */
    public static Map<String, RelationPathNode> parse(String relations) {
        Map<String, RelationPathNode> root = new LinkedHashMap<>();
        if (relations == null || relations.isBlank()) {
            return root;
        }
        for (String path : relations.split(",")) {
            if (path.isBlank()) {
                continue;
            }
            Map<String, RelationPathNode> currentLevel = root;
            for (String segment : path.split("\\.")) {
                String fieldName = segment.trim();
                if (fieldName.isEmpty()) {
                    continue;
                }
                RelationPathNode node = currentLevel.computeIfAbsent(fieldName, RelationPathNode::new);
                currentLevel = node.children;
            }
        }
        return root;
    }

    public String getField() {
        return field;
    }

    public Map<String, RelationPathNode> getChildren() {
        return children;
    }

    public boolean hasChildren() {
        return !children.isEmpty();
    }
}