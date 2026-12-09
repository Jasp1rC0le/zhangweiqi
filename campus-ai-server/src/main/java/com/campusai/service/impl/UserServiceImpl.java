package com.campusai.service.impl;

import com.campusai.dto.CreateUserRequest;
import com.campusai.exception.UsernameAlreadyExistsException;
import com.campusai.mapper.UserMapper;
import com.campusai.security.AccountPasswordPolicy;
import com.campusai.service.UserService;
import com.campusai.user.entity.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.campusai.mapper.SchoolMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final SchoolMapper schoolMapper;
    private final JdbcTemplate jdbc;
    private final com.campusai.teaching.TeachingIdentityService identities;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.campusai.teaching.TeachingSelectionService studentSelection;

    public UserServiceImpl(
            UserMapper userMapper,
            SchoolMapper schoolMapper,
            PasswordEncoder passwordEncoder,
            JdbcTemplate jdbc,
            com.campusai.teaching.TeachingIdentityService identities) {
        this.userMapper = userMapper;
        this.schoolMapper = schoolMapper;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.identities = identities;
    }
    @Override
    public User getById(Long id) {
        return userMapper.findById(id);
    }

    @Override
    @Transactional
    public User register(CreateUserRequest request) {
        AccountPasswordPolicy.validateNew(request.getPassword());
        String identity = identities.registrationRole(request.getTeachingIdentity());
        boolean withStudentIdentity = request.getStudentNumber()!=null || request.getStudentName()!=null;
        if(withStudentIdentity){
            if(!"STUDENT".equals(identity)||request.getStudentNumber()==null||request.getStudentNumber().isBlank()||request.getStudentName()==null||request.getStudentName().isBlank())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请填写本人学号和姓名");
            if(studentSelection==null||!studentSelection.nameClaimsAvailable())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"学籍注册尚未开放，本次未创建账号");
        }
        if (!Boolean.TRUE.equals(request.getPrivacyAccepted())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先阅读并同意隐私说明");
        }
        if (!com.campusai.security.PrivacyPolicyVersion.CURRENT.equals(request.getPolicyVersion())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "隐私说明已更新，请刷新页面并重新阅读同意");
        }
        String username = request.getUsername().trim();
        String nickname = request.getNickname().trim();

        User existingUser = userMapper.findByUsername(username);

        if (existingUser != null) {
            throw new UsernameAlreadyExistsException("用户名已存在");
        }
        if (schoolMapper.findActiveById(request.getSchoolId()) == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "学校不存在或暂不可用"
            );
        }
        // Match the existing claim/review lock order before inserting the new account.
        if(withStudentIdentity)jdbc.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE",request.getSchoolId());

        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(
                passwordEncoder.encode(request.getPassword())
        );
        user.setNickname(nickname);
        user.setSchoolId(request.getSchoolId());
        user.setRole("STUDENT");
        user.setStatus(1);

        int affectedRows = userMapper.insert(user);

        if (affectedRows != 1) {
            throw new IllegalStateException("用户创建失败");
        }

        jdbc.update("INSERT INTO user_privacy_consents (user_id, policy_version) VALUES (?, ?)",
                user.getId(), request.getPolicyVersion());

        if (!"STUDENT".equals(identity)) identities.apply(user.getId(), new com.campusai.teaching.TeachingIdentityService.Apply(identity, 0));
        if(withStudentIdentity)studentSelection.claim(user.getId(),new com.campusai.teaching.TeachingSelectionService.Claim(request.getStudentNumber(),0,request.getStudentName()));

        return userMapper.findById(user.getId());
    }
}
