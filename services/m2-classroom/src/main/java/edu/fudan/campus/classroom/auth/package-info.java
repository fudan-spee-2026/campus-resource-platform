/**
 * 登录与身份认证（公共层 D，第二组）：
 * {@code POST /auth/login}（外部经 nginx 即 /api/auth/login）、JWT 签发（jjwt HS256）、
 * 三服务通用验签由 common security JwtVerifier 提供。
 * 对应需求：RD-04。
 */
package edu.fudan.campus.classroom.auth;
