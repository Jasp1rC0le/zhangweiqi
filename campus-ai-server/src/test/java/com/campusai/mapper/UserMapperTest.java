package com.campusai.mapper;

import com.campusai.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(
        named = "RUN_MYSQL_INTEGRATION_TESTS",
        matches = "true"
)
class UserMapperTest {

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry properties) {
        String schema=System.getenv("MAPPER_TEST_MYSQL_SCHEMA");
        String port=System.getenv("MAPPER_TEST_MYSQL_PORT");
        assertTrue(schema!=null && schema.matches("campthink_mapper_20261118_[a-f0-9]{12}"),"Use a fresh synthetic mapper schema");
        assertTrue(port!=null && port.matches("[0-9]{4,5}") && Integer.parseInt(port)>=1024 && Integer.parseInt(port)<=65535,"Use an explicit loopback MySQL port");
        String user=System.getenv("MAPPER_TEST_MYSQL_USER"),password=System.getenv("MAPPER_TEST_MYSQL_PASSWORD");
        assertNotNull(user);assertFalse(user.isBlank());assertNotNull(password);assertFalse(password.isBlank());
        properties.add("spring.datasource.url",()->"jdbc:mysql://127.0.0.1:"+port+"/"+schema+"?serverTimezone=Asia/Shanghai&characterEncoding=utf8");
        properties.add("spring.datasource.username",()->user);
        properties.add("spring.datasource.password",()->password);
        properties.add("spring.sql.init.mode",()->"never");
        properties.add("app.jobs.enabled",()->"false");
    }

    @Autowired
    private UserMapper userMapper;

    @Test
    void testFindById() {
        User user = userMapper.findById(1L);
        assertNotNull(user);
        assertEquals(1L,user.getId());
        assertEquals(1L,user.getSchoolId());
        assertEquals("native_mapper_fixture",user.getUsername());
    }
}
