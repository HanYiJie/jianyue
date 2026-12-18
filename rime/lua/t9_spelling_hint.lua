-- 九键：候选拼音注释（spelling_hints）精简
-- 常见字不显示拼音；多音字、非常用字保留，方便辨音。
-- 在 t9.schema.yaml 的 engine/filters 中加入：
--   - lua_filter@*t9_spelling_hint

local M = {}

local function build_set(chars)
    local t = {}
    if not chars or chars == "" then
        return t
    end
    for _, cp in utf8.codes(chars) do
        t[utf8.char(cp)] = true
    end
    return t
end

function M.init(env)
    local ok1, poly = pcall(require, "t9_polyphones")
    local ok2, common = pcall(require, "t9_common_chars")
    env.polyphones = build_set(ok1 and poly or "")
    env.common_chars = build_set(ok2 and common or "")
end

local function should_keep_comment(env, text)
    -- 只处理单字；词组不显示拼音声旁
    if not text or text == "" then
        return false
    end
    local len = utf8.len(text)
    if not len or len ~= 1 then
        return false
    end
    -- 非汉字（数字/英文/符号）不显示
    local cp = utf8.codepoint(text)
    if not cp or cp < 0x4E00 or cp > 0x9FFF then
        -- 兼容扩展区罕见字：仍保留注释
        if cp and cp >= 0x3400 then
            return true
        end
        return false
    end
    if env.polyphones[text] then
        return true
    end
    if not env.common_chars[text] then
        return true
    end
    return false
end

function M.func(input, env)
    for cand in input:iter() do
        local comment = cand.comment
        if comment and comment ~= "" and not should_keep_comment(env, cand.text) then
            cand:get_genuine().comment = ""
        end
        yield(cand)
    end
end

return M
