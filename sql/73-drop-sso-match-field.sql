-- ============================================================
-- 73 认人一律按工号：删除 sso_match_field，泛微的 sso_userinfo_field 统一为工号
-- ------------------------------------------------------------
-- 背景（2026-11-26）：
--   sso_match_field 这一列（loginid / workcode 二选一）把两件不同的事混在了一起 ——
--   「对方接口返回的是什么」和「拿这个值去人员表哪一列查人」。
--   混在一起的后果实测过：维度 7（新材料，新泛微 :7080）配成 loginid 时，
--   用手机号登录的那批人直接查不到人；配成 workcode 才对。
--
-- 为什么现在可以固定成工号：
--   老泛微（:8080）在岗 2309 人里，用工号查得到 2309 人，用登录名只查得到 773 人。
--   那 773 人的登录名逐个拿去工号列比对：609 人是同一人、0 人查错人、164 人查不到。
--   也就是说「改按工号」只会多认人、不会认错人。
--
--   但前提是<b>身份值本身也必须是工号</b>。库里维度 4 / 5 的 sso_userinfo_field
--   还写着 'id'（＝登录名），只改匹配列不改它，那 164 人就登不进来了。
--   所以本脚本两件事一起做：删掉匹配列，并把泛微维度的身份字段统一成
--   attributes.workcode。代码侧也一样固定（WeaverProvider.fixedIdentityField），
--   库和代码指向同一处，配置页上那一栏变成只读展示。
--
-- 三方系统怎么办：
--   ticket / oauth2 协议仍然要人填「用户标识字段」，但接口约定改成必须返回工号 ——
--   这写进了 IdentityProvider#fixedIdentityField 的注释，接入方对齐即可。
--
-- 改什么：
--   - 约束 CK_di_match_field   （先删约束，否则 DROP COLUMN 会失败）
--   - 列   sso_match_field
--   ~ 泛微维度（sso_provider_type='weaver'）的 sso_userinfo_field → 'attributes.workcode'
--
-- 幂等：约束/列已不存在时跳过。
-- 回滚：
--   ALTER TABLE dbo.uf_assess_dimension_integration
--       ADD sso_match_field VARCHAR(32) NOT NULL CONSTRAINT DF_di_match_field DEFAULT 'workcode';
--   ALTER TABLE dbo.uf_assess_dimension_integration
--       ADD CONSTRAINT CK_di_match_field CHECK (sso_match_field IN ('loginid','workcode'));
--   （回滚后所有维度都是 workcode —— 与现在的行为一致，不会有人因此登不进来）
-- ============================================================

USE ecology;
GO

-- 1) 先摘约束：CK_di_match_field 引用了这列，不删它 DROP COLUMN 会报错
IF EXISTS (SELECT 1 FROM sys.check_constraints
           WHERE parent_object_id = OBJECT_ID('dbo.uf_assess_dimension_integration')
             AND name = 'CK_di_match_field')
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration DROP CONSTRAINT CK_di_match_field;
    PRINT 'CK_di_match_field 已删除';
END
ELSE
    PRINT 'CK_di_match_field 不存在，跳过';
GO

-- 2) 再删列
IF EXISTS (SELECT 1 FROM sys.columns
           WHERE object_id = OBJECT_ID('dbo.uf_assess_dimension_integration') AND name = 'sso_match_field')
BEGIN
    ALTER TABLE dbo.uf_assess_dimension_integration DROP COLUMN sso_match_field;
    PRINT 'sso_match_field 已删除';
END
ELSE
    PRINT 'sso_match_field 不存在，跳过';
GO

-- 3) 泛微维度的身份字段统一成工号
--
--    为什么必须在删匹配列的同一次里改：删了匹配列之后，谁去人员表都是按 workcode 查，
--    而这些行若还写着 'id'（登录名），它们拿到的是登录名 —— 登录名拿去 workcode 列查，
--    164 人查不到。这一步不是「顺手清理」，是删列能成立的前提。
--
--    只动 weaver：ticket / oauth2 的对方接口不归我们定，硬改会把人家本来的字段名冲掉。
UPDATE dbo.uf_assess_dimension_integration
   SET sso_userinfo_field = 'attributes.workcode'
 WHERE sso_provider_type = 'weaver'
   AND (sso_userinfo_field IS NULL OR sso_userinfo_field <> 'attributes.workcode');
PRINT CONCAT('泛微维度的 sso_userinfo_field 已统一为 attributes.workcode，影响 ',
             @@ROWCOUNT, ' 行');
GO

-- 4) 落库前先看一眼：哪些维度现在是什么
SELECT dimension_id, sso_provider_type, sso_userinfo_field
  FROM dbo.uf_assess_dimension_integration
 ORDER BY dimension_id;
GO
