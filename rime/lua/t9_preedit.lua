-- 九宫格：把候选的 preedit 从数字码换成拼音/英文（comment 或 text）。
-- 在 engine/filters 增加 - lua_filter@*t9_preedit
local function t9_preedit(input, env)
    for cand in input:iter() do
        local g = cand:get_genuine()
        local comment = cand.comment
        if comment ~= nil and comment ~= "" then
            -- 中文候选：comment 是拼音（spelling_hints）
            g.preedit = comment
        elseif string.find(cand.text, "%w+") ~= nil then
            -- 英文等：用候选文本本身
            g.preedit = cand.text
        end
        yield(cand)
    end
end

return t9_preedit
