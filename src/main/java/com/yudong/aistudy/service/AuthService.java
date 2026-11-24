package com.yudong.aistudy.service;

import com.yudong.aistudy.model.dto.auth.RegisterDTO;
import com.yudong.aistudy.model.dto.auth.LoginDTO;
import com.yudong.aistudy.model.vo.auth.LoginVO;
import com.yudong.aistudy.model.vo.auth.UserVO;

public interface AuthService {

    UserVO register(RegisterDTO dto);

    LoginVO login(LoginDTO dto);
}
