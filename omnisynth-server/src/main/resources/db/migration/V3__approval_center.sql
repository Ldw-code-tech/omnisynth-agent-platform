-- 统一发布审批中心：智能体 / 工作流共用一张审批单
CREATE TABLE IF NOT EXISTS os_approval (
    id             VARCHAR(64)  NOT NULL PRIMARY KEY,
    targetType     VARCHAR(20)  NOT NULL,
    targetId       VARCHAR(64)  NOT NULL,
    targetName     VARCHAR(120) NOT NULL,
    targetVersion  VARCHAR(40),
    applicant      VARCHAR(40)  NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    reviewer       VARCHAR(40),
    reviewedAt     TIMESTAMP,
    opinion        VARCHAR(1000),
    snapshotJson   TEXT,
    createdAt      TIMESTAMP    NOT NULL,
    tenantId       VARCHAR(40)
);

CREATE INDEX IF NOT EXISTS idx_approval_target ON os_approval (targetType, targetId);
CREATE INDEX IF NOT EXISTS idx_approval_status ON os_approval (status);
