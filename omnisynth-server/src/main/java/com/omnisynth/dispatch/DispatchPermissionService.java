package com.omnisynth.dispatch;

import com.omnisynth.auth.UserEntity;
import com.omnisynth.auth.UserRepository;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.TenantScope;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 调度中心权限校验。
 *
 * <p>admin 可管理租户内全部项目；项目 owner 拥有全部权限；
 * member 可派发与处理任务；observer 只读。
 * 所有查询强制携带 tenantId，跨租户访问按「不存在」处理，避免资源探测。</p>
 */
@Service
public class DispatchPermissionService {

    private final DispatchProjectRepository projectRepository;
    private final DispatchProjectMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final TenantScope tenantScope;

    public DispatchPermissionService(DispatchProjectRepository projectRepository,
                                     DispatchProjectMemberRepository memberRepository,
                                     UserRepository userRepository,
                                     TenantScope tenantScope) {
        this.projectRepository = projectRepository;
        this.memberRepository = memberRepository;
        this.userRepository = userRepository;
        this.tenantScope = tenantScope;
    }

    public String currentTenantId() {
        return tenantScope.currentTenantId();
    }

    /** 读取项目；跨租户或不存在统一抛 404 */
    public DispatchProjectEntity requireProject(String projectId) {
        return projectRepository.findByIdAndTenantId(projectId, currentTenantId())
                .orElseThrow(() -> BizException.notFound("调度项目不存在或无权访问：" + projectId));
    }

    /** 读取任务所属项目并校验可读性 */
    public DispatchProjectEntity requireProjectForTask(DispatchTaskEntity task) {
        return requireProject(task.getProjectId());
    }

    /** 是否有管理权限（建项目、加成员/智能体、派发、验收） */
    public void requireManage(DispatchProjectEntity project) {
        if (isAdmin() || project.getOwnerId().equals(ActorContext.get())
                || hasRole(project, "owner") || hasRole(project, "member")) {
            return;
        }
        throw new BizException(403, "当前项目组内无管理权限");
    }

    /** 是否有只读权限 */
    public void requireRead(DispatchProjectEntity project) {
        if (isAdmin() || project.getOwnerId().equals(ActorContext.get())
                || hasRole(project, "owner") || hasRole(project, "member") || hasRole(project, "observer")) {
            return;
        }
        throw new BizException(403, "不属于该项目组，无权访问");
    }

    /** 当前用户在项目中的角色，用于前端展示 */
    public String myRole(DispatchProjectEntity project) {
        if (isAdmin() || project.getOwnerId().equals(ActorContext.get())) {
            return "owner";
        }
        return memberRepository.findByProjectIdAndUserIdAndTenantId(
                        project.getId(), ActorContext.get(), currentTenantId())
                .map(DispatchProjectMemberEntity::getRole)
                .orElse("none");
    }

    private boolean hasRole(DispatchProjectEntity project, String role) {
        return memberRepository.findByProjectIdAndUserIdAndTenantId(
                        project.getId(), ActorContext.get(), currentTenantId())
                .map(member -> role.equals(member.getRole()))
                .orElse(false);
    }

    /** 优先读请求属性，异步线程回退用户档案 */
    private boolean isAdmin() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            Object role = servletAttributes.getRequest().getAttribute("omni.role");
            if (role instanceof String text && !text.isBlank()) {
                return "admin".equals(text);
            }
        }
        return userRepository.findFirstByName(ActorContext.get())
                .map(UserEntity::getRole)
                .filter(role -> role != null && role.equals("admin"))
                .isPresent();
    }
}
