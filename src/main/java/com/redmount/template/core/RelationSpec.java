package com.redmount.template.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 关系请求串的解析结果(关系树).
 * <p>
 * 文法只有两种分隔符:
 * <ul>
 *     <li>{@code ,} 分隔同一层的关系</li>
 *     <li>{@code .} 表示往下一层</li>
 * </ul>
 * 支持的写法:
 * <ul>
 *     <li>{@code teachers} —— 一层</li>
 *     <li>{@code teachers.clazzes} —— 两层, teachers 会被自动带上, 不必单列</li>
 *     <li>{@code teachers.clazzes.adviser} —— 任意层数(受最大深度限制)</li>
 *     <li>{@code teachers.clazzes,teachers.students} —— 同一关系的多条路径自动合并成一棵树, teachers 只查一次</li>
 *     <li>{@code teachers.clazzes,adviser} —— 多个根关系</li>
 * </ul>
 * 括号写法(如 {@code teachers(clazzes,students)})已废弃, 出现时按非法字符忽略.
 *
 * @author 朱峰
 */
public class RelationSpec {

    /**
     * 关系树的一个节点,代表一次关系装载
     */
    public static class Node {
        /**
         * 关系属性名(实体上的属性名,不是数据库列名)
         */
        private final String name;
        /**
         * 在这个关系装载完之后,还要继续往下带的关系
         */
        private final Map<String, Node> children = new LinkedHashMap<>();

        public Node(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public Collection<Node> getChildren() {
            return children.values();
        }

        public boolean hasChildren() {
            return !children.isEmpty();
        }

        public Map<String, Node> getChildrenMap() {
            return children;
        }
    }

    private final Map<String, Node> roots = new LinkedHashMap<>();

    public Collection<Node> roots() {
        return roots.values();
    }

    public boolean isEmpty() {
        return roots.isEmpty();
    }

    /**
     * 解析关系请求串
     *
     * @param relations 形如 {@code teachers.clazzes.adviser,students} 的字符串
     * @return 关系树, 空串返回空树
     */
    public static RelationSpec parse(String relations) {
        RelationSpec spec = new RelationSpec();
        if (relations == null || relations.trim().isEmpty()) {
            return spec;
        }
        for (String part : relations.split(",")) {
            String path = part.trim();
            if (path.isEmpty()) {
                continue;
            }
            addDotted(spec.roots, path.split("\\."), 0);
        }
        return spec;
    }

    /**
     * 按点号逐级建立节点, 前缀相同则复用已有节点(即父级自动带上)
     */
    private static void addDotted(Map<String, Node> target, String[] segments, int index) {
        if (index >= segments.length) {
            return;
        }
        String name = segments[index].trim();
        if (name.isEmpty()) {
            return;
        }
        Node node = target.computeIfAbsent(name, Node::new);
        addDotted(node.children, segments, index + 1);
    }

    /**
     * 把整棵树的层序列出来(仅用于日志/调试)
     */
    @Override
    public String toString() {
        List<String> paths = new ArrayList<>();
        for (Node root : roots.values()) {
            collectPaths(root, root.getName(), paths);
        }
        return String.join(",", paths);
    }

    private void collectPaths(Node node, String prefix, List<String> paths) {
        if (!node.hasChildren()) {
            paths.add(prefix);
            return;
        }
        for (Node child : node.getChildren()) {
            collectPaths(child, prefix + "." + child.getName(), paths);
        }
    }
}