package com.redmount.template.core.query;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * relations 参数解析的单元测试.
 */
class RelationPathNodeTest {

    @Test
    @DisplayName("空入参返回空树")
    void parseBlank() {
        assertTrue(RelationPathNode.parse(null).isEmpty());
        assertTrue(RelationPathNode.parse(" ").isEmpty());
    }

    @Test
    @DisplayName("逗号分隔的多条路径")
    void parseMultiplePaths() {
        Map<String, RelationPathNode> root = RelationPathNode.parse("students,adviser");
        assertEquals(2, root.size());
        assertFalse(root.get("students").hasChildren());
    }

    @Test
    @DisplayName("点路径逐层展开")
    void parseNestedPath() {
        Map<String, RelationPathNode> root = RelationPathNode.parse("students.examRecords.items");
        assertNotNull(root.get("students"));
        RelationPathNode examRecords = root.get("students").getChildren().get("examRecords");
        assertNotNull(examRecords);
        assertTrue(examRecords.getChildren().containsKey("items"));
    }

    @Test
    @DisplayName("同一前缀只解析一次")
    void parseSharedPrefix() {
        Map<String, RelationPathNode> root = RelationPathNode.parse("students.examRecords,students.clazz");
        assertEquals(1, root.size());
        assertEquals(2, root.get("students").getChildren().size());
    }
}