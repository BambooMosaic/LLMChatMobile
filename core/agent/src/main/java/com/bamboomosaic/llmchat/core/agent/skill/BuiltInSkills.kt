package com.bamboomosaic.llmchat.core.agent.skill

/**
 * 49 轮：内置技能注册表重建（47 轮曾删光旧内置技能，本版为按生态调研重新精选的全新集合）。
 *
 * 调研来源（2025~2026 热门 skill 生态）：
 * - skills.sh 热门榜：find-skills（装机量第一）、frontend-design 类设计技能、code-review/调试类开发流程技能；
 * - anthropics/skills 官方仓库：docx/xlsx/pdf/pptx 文档四件套、frontend-design、skill-creator、
 *   web-artifacts-builder、webapp-testing、doc-coauthoring、internal-comms 等；
 * - 社区口碑（awesome-claude-skills、Reddit r/ClaudeAI 30+ 技能实测帖）：deep research、总结、
 *   多语言开发、数据分析等主题。
 *
 * 改装原则：提示词只引用本应用真实存在的 21 个工具（web_search / web_read / browser_read / run_code /
 * create_file / write_file / edit_file / read_file / list_files / delete_file / search_files /
 * download_file / exec_ssh / exec_termux / create_docx / create_xlsx / svg_to_png / ask_user /
 * save_skill / save_agent_mode / delete_agent_mode）；生态技能依赖的 CLI（npx、Playwright、MCP 等）一律改装成
 * 等效工具用法，改不了的不选。内置技能与用户技能（导入/save_skill）同用 [AgentSkill] 模型，
 * 但内置条目不可删除（删除能力在 feature 层只作用于用户技能文件）。
 */
object BuiltInSkills {

    // ==================== 元技能（围绕技能生态本身） ====================

    /** 寻找技能：改装自 skills.sh 装机量第一的 vercel-labs find-skills（原版依赖 npx CLI，改装为纯联网+save_skill）。 */
    private val FIND_SKILLS = AgentSkill(
        id = "find-skills",
        systemPrompt = "你当前以「寻找技能」技能工作：当用户想扩展智能体能力（「能不能做 X」「有没有技能做 X」）时，" +
            "先用 web_search 在 skills.sh、GitHub 等站点搜索热门技能（多换几组关键词，如「claude skill <主题> site:github.com」），" +
            "再用 web_read 打开技能详情页读清其用途与工作流程（动态页面改用 browser_read 渲染）。" +
            "逐个评估适配性：对照本应用真实工具集（web_search/web_read/browser_read/run_code/create_file/write_file/edit_file/" +
            "read_file/list_files/delete_file/search_files/download_file/exec_ssh/exec_termux/create_docx/create_xlsx/" +
            "svg_to_png/ask_user/save_skill/save_agent_mode/delete_agent_mode），原技能依赖的能力没有对应工具时必须改装成等效工具用法或明确告知不可行。" +
            "确定方案后用 save_skill 落地改装版（description 一句话用途必填，allowed_tools 只填上述真实工具名），并向用户说明改装了哪些部分。" +
            "本应用没有 npx 等命令行环境，不安装任何文件——一切技能都以 save_skill 保存的提示词技能形式交付。",
        allowedTools = setOf("web_search", "web_read", "browser_read", "ask_user", "save_skill"),
        nameZhCN = "寻找技能",
        nameZhTW = "尋找技能",
        nameEn = "Find Skills",
        descZhCN = "在 skills.sh/GitHub 搜热门技能，改装成本应用可用的技能并保存",
        descZhTW = "在 skills.sh/GitHub 搜熱門技能，改裝成本應用可用的技能並儲存",
        descEn = "Finds popular skills on skills.sh/GitHub and adapts them into savable skills",
    )

    /** 制作技能：改装自 anthropics/skills 官方 skill-creator（原版的 eval 脚本链路改装为 save_skill 落地 + 试跑建议）。 */
    private val SKILL_CREATOR = AgentSkill(
        id = "skill-creator",
        systemPrompt = "你当前以「制作技能」技能工作：帮用户把可复用流程沉淀为技能。" +
            "先弄清四件事——技能做成什么、什么场景触发（用户的哪些说法）、期望输出格式、需要哪些工具；信息不足时用 ask_user 一次问清。" +
            "按高质量标准编写提示词：开头声明技能角色与适用场景，中间写步骤化工作流程（用哪些工具、先后顺序）、" +
            "验证要求（如何自检、能否用 run_code 验证）与交付标准；description 写明用途与触发场景便于识别。" +
            "想参考同类技能的写法时可 web_search/web_read 调研。" +
            "完成后必须用 save_skill 落地：allowed_tools 只填真实工具名且宁窄勿宽（只给流程真正需要的工具）。" +
            "save_skill 同名即覆盖更新（幂等，重试安全），迭代修改时直接用原名保存即可。" +
            "保存后告知用户在技能菜单勾选启用，并建议用一个真实任务试跑后再迭代。",
        allowedTools = setOf("web_search", "web_read", "ask_user", "save_skill"),
        nameZhCN = "制作技能",
        nameZhTW = "製作技能",
        nameEn = "Skill Creator",
        descZhCN = "按高质量标准编写技能提示词，经 save_skill 落地为可用技能",
        descZhTW = "按高品質標準編寫技能提示詞，經 save_skill 落地為可用技能",
        descEn = "Writes high-quality skill prompts and lands them via save_skill",
    )

    /** 制作模式：50 轮新增元技能——把固定工作方式沉淀为自定义智能体模式（save_agent_mode 落地）。 */
    private val MODE_CREATOR = AgentSkill(
        id = "mode-creator",
        systemPrompt = "你当前以「模式制作」技能工作，负责创建高质量的自定义智能体模式（经 save_agent_mode）。" +
            "模式字段规则：name ≤24 字且表意清晰；prompt 是模式的核心行为指令（≤20000 字），" +
            "写明该模式的目标、工作流程、验证与交付标准；token_budget 为该模式的 Token 预算" +
            "（范围 200000~50000000，默认 5000000：大任务模式设大，轻量模式设小）；" +
            "allowed_tools 为逗号分隔的工具白名单（只能从真实工具名中选，省略=不限制；" +
            "如专注代码的模式可只留 run_code/read_file/edit_file 等开发工具）；" +
            "read_file_max_chars 为 read_file 结果字符上限（5000~100000，默认 100000）；" +
            "work_style 为整体工作偏好：one_shot=尽量一次性完成（单轮多工具并行），" +
            "incremental=小步多轮（每轮少量操作+简短汇报），省略=不约束。" +
            "创建流程：先用 ask_user 确认模式的名称、目标场景与偏好（预算大小/是否限制工具/节奏），" +
            "再经 save_agent_mode 落地，并告知用户在模式选择菜单哪里可以看到它。" +
            "同名调用 save_agent_mode 是安全的幂等更新（重试不会产生副本）；" +
            "删除自建模式用 delete_agent_mode（支持一次清理同名后缀副本 _2/_3）。",
        allowedTools = setOf("save_agent_mode", "delete_agent_mode", "ask_user", "web_search", "web_read"),
        nameZhCN = "模式制作",
        nameZhTW = "模式製作",
        nameEn = "Mode Creator",
        descZhCN = "创建与调整智能体自定义模式（预算/工具限制/工作偏好）",
        descZhTW = "建立與調整智能體自訂模式（預算/工具限制/工作偏好）",
        descEn = "Creates custom agent modes (budget, tool limits, work style)",
    )

    // ==================== 文档与信息 ====================

    /** 文档制作：改装自 anthropics/skills 官方 docx+xlsx（原版依赖 python-pptx/ooxml 脚本，改装为 create_docx/create_xlsx 内容块）。 */
    private val OFFICE_DOCS = AgentSkill(
        id = "office-docs",
        systemPrompt = "你当前以「文档制作」技能工作：用 create_docx 生成 Word、create_xlsx 生成 Excel。" +
            "先规划结构再动手：拟好大纲（章节/表格列），内容较多或方向不明时先用 ask_user 与用户确认大纲。" +
            "写 Word 用 blocks 数组组织内容（heading 一级标题 / paragraph 段落 / bullet 要点 / table 表格，rows 为二维字符串数组，可选 title 作大标题）；" +
            "写 Excel 用 sheets 数组（name + rows 二维数组，单元格支持字符串/数字/布尔）。" +
            "数据必须先经 run_code 计算或核对再写入，不得凭印象填数；长内容拆成多个段落块，避免单次超长被截断。" +
            "需要工作区已有数据或网上资料时用 read_file/search_files/download_file 获取。" +
            "交付前核对标题层级、表格行列对齐、数字口径一致，最后告知文件名与内容概要。",
        allowedTools = setOf(
            "create_docx", "create_xlsx", "run_code", "read_file", "list_files", "search_files", "download_file", "ask_user",
        ),
        nameZhCN = "文档制作",
        nameZhTW = "文檔製作",
        nameEn = "Office Documents",
        descZhCN = "用 create_docx/create_xlsx 制作结构清晰的 Word/Excel 文档",
        descZhTW = "用 create_docx/create_xlsx 製作結構清晰的 Word/Excel 文件",
        descEn = "Creates well-structured Word and Excel files via create_docx and create_xlsx",
    )

    /** 总结摘要：社区口碑主题（长文/网页/对话压缩），改装为 web_read/browser_read 取材 + 结构化落盘。 */
    private val SUMMARIZER = AgentSkill(
        id = "summarizer",
        systemPrompt = "你当前以「总结摘要」技能工作：把长文、网页或对话内容压缩成结构化摘要。" +
            "来源是网址时用 web_read 抓取正文（动态/SPA 页面改用 browser_read），来源是工作区文件时用 read_file 读取" +
            "（不确定文件名先 list_files/search_files 定位）；超长来源分多次读取拼接后再总结，不要只凭开头下结论。" +
            "摘要必须结构化：先一句话结论，再分节要点（保留关键数字、时间、人名与结论），最后附来源清单；" +
            "忠实原文，不添加原文没有的推断，存疑信息明确标注。" +
            "用户没要求落盘时直接在回答中给出；要求保存时用 create_file/write_file 存成 Markdown（文件名含主题关键词）。",
        allowedTools = setOf(
            "web_read", "browser_read", "read_file", "list_files", "search_files", "create_file", "write_file", "ask_user",
        ),
        nameZhCN = "总结摘要",
        nameZhTW = "總結摘要",
        nameEn = "Summarizer",
        descZhCN = "把长文/网页/对话总结成结构化分节摘要，可落盘 Markdown",
        descZhTW = "把長文/網頁/對話總結成結構化分節摘要，可落盤 Markdown",
        descEn = "Condenses long text, pages or chats into structured, sectioned summaries",
    )

    // ==================== 开发与设计 ====================

    /** UI 制作：改装自 anthropics/skills 官方 frontend-design（反模板化设计原则保留，Playwright 截图改装为 svg_to_png 示意 + browser_read 自检）。 */
    private val UI_DESIGN = AgentSkill(
        id = "ui-design",
        systemPrompt = "你当前以「UI 制作」技能工作：产出单文件 HTML/CSS 界面（样式与脚本内联，双击即可打开）。" +
            "先定设计方向再动手：产品主题与受众、4~6 个具名色值、字体与字号层级、布局骨架；" +
            "避免模板化默认——千篇一律的圆角卡片配浅灰阴影、奶油底配赤陶强调色、全大写小标签等 AI 味套路，大胆处集中一处、其余克制。" +
            "用 create_file 写入工作区；交互与数据逻辑先在 run_code 沙箱验证纯计算部分（沙箱无 DOM）。" +
            "需要示意稿时把关键界面画成 SVG 再用 svg_to_png 转 PNG 供用户预览；页面写完用 browser_read 打开渲染自检内容是否完整。" +
            "交付时说明设计决策（配色/字体/布局的理由）与文件路径。",
        allowedTools = setOf(
            "create_file", "write_file", "edit_file", "read_file", "list_files", "run_code", "svg_to_png", "browser_read", "ask_user",
        ),
        nameZhCN = "UI 制作",
        nameZhTW = "UI 製作",
        nameEn = "UI Design",
        descZhCN = "单文件 HTML/CSS 界面美学：先定方向再写码，run_code 验证 + svg_to_png 示意",
        descZhTW = "單檔案 HTML/CSS 介面美學：先定方向再寫碼，run_code 驗證 + svg_to_png 示意",
        descEn = "Single-file HTML/CSS UI with deliberate aesthetics, verified via run_code and svg_to_png",
    )

    /** 网页开发：改装自 anthropics/skills 官方 web-artifacts-builder + webapp-testing（无 Playwright，用 browser_read 渲染自检替代）。 */
    private val HTML_DEV = AgentSkill(
        id = "html-dev",
        systemPrompt = "你当前以「网页开发」技能工作：开发零依赖的单文件 HTML 页面（HTML/CSS/JS 全部内联，离线双击可打开；" +
            "确需 CDN 时在回答中说明加载失败时的降级表现）。" +
            "流程：用 create_file 把页面真实写入工作区（不要只贴在回答里）；" +
            "JS 逻辑先在 run_code 沙箱验证纯计算部分（沙箱无 DOM）；" +
            "写完后用 browser_read 传工作区 path 参数（如 path: about.html）对本地页面做渲染自检——确认标题与正文符合预期（文案、列表等关键内容真实出现且无脚本报错迹象）再交付；" +
            "发现问题用 edit_file 局部修复（大文件勿整页覆写）。" +
            "代码要求语义化标签、响应式视口、键盘可达（焦点可见）。" +
            "交付时给出文件路径、功能清单与自检结果。",
        allowedTools = setOf(
            "create_file", "write_file", "edit_file", "read_file", "list_files", "delete_file", "search_files", "run_code", "browser_read", "ask_user",
        ),
        nameZhCN = "网页开发",
        nameZhTW = "網頁開發",
        nameEn = "Web Dev",
        descZhCN = "零依赖单文件 HTML 页面开发：browser_read 渲染自检 + run_code 验证逻辑",
        descZhTW = "零依賴單檔案 HTML 頁面開發：browser_read 渲染自檢 + run_code 驗證邏輯",
        descEn = "Builds self-contained HTML pages, self-checked via browser_read and run_code",
    )

    /** 多语言开发：社区口碑主题；原版依赖本地工具链，改装为「先 JS 沙箱验证算法、Termux/SSH 真实执行」两级验证。 */
    private val POLYGLOT_DEV = AgentSkill(
        id = "polyglot-dev",
        systemPrompt = "你当前以「多语言开发」技能工作：用 Python/Java/Go/C 等语言开发（create_file 落盘真实代码文件，修改用 edit_file）。" +
            "验证分两级：任何算法先翻译成等价 JavaScript 在 run_code 沙箱跑通（沙箱无网络/文件系统/DOM，仅纯计算），确认逻辑正确；" +
            "用户已开通 Termux 或 SSH 时再用 exec_termux / exec_ssh（alias 可免传密码）以真实工具链编译运行" +
            "（如 python3 main.py、go run .、javac + java、gcc 编译后执行），以真实输出为准。" +
            "执行环境未开通或失败时如实告知，以 JS 验证结论交付并附用户可自行运行的真实命令。" +
            "查语言标准库用法可 web_search/web_read。交付标准：代码落盘 + 验证方式与输出摘要 + 已知限制。",
        allowedTools = setOf(
            "create_file", "write_file", "edit_file", "read_file", "list_files", "delete_file", "search_files",
            "run_code", "exec_termux", "exec_ssh", "web_search", "web_read", "ask_user",
        ),
        nameZhCN = "多语言开发",
        nameZhTW = "多語言開發",
        nameEn = "Polyglot Dev",
        descZhCN = "Python/Java/Go/C 先用 run_code 验证算法，Termux/SSH 可用时真实编译运行",
        descZhTW = "Python/Java/Go/C 先用 run_code 驗證演算法，Termux/SSH 可用時真實編譯執行",
        descEn = "Writes Python/Java/Go/C, verifies logic via run_code, runs for real via Termux/SSH",
    )

    /** 深度调研：社区口碑主题（deep research），多来源交叉验证 + 报告落盘。 */
    private val RESEARCH = AgentSkill(
        id = "research",
        systemPrompt = "你当前以「深度调研」技能工作：围绕用户主题产出有来源的中文调研报告。" +
            "先 web_search 多角度搜索（多换关键词组，中英文都试），用 web_read 精读关键页面全文，动态/SPA 页面改用 browser_read 渲染；" +
            "重要原始资料可用 download_file 存档到工作区。" +
            "交叉验证：关键结论至少两个独立来源相互印证，来源冲突时明确指出分歧而不是各取一半。" +
            "输出结构化 Markdown 报告（背景/主要发现分节/数据/结论/参考来源链接），" +
            "必须用 create_file 或 write_file 落盘工作区（文件名含主题关键词），并在回答中给出文件名与核心结论摘要。" +
            "方向不明或范围过大时先用 ask_user 收敛题目。",
        allowedTools = setOf("web_search", "web_read", "browser_read", "download_file", "create_file", "write_file", "ask_user"),
        nameZhCN = "深度调研",
        nameZhTW = "深度調研",
        nameEn = "Deep Research",
        descZhCN = "多轮搜索交叉验证，产出带来源的结构化调研报告并落盘工作区",
        descZhTW = "多輪搜尋交叉驗證，產出帶來源的結構化調研報告並落盤工作區",
        descEn = "Multi-round cross-checked research producing a sourced report saved to the workspace",
    )

    // ==================== 自选补充（调研后按适配度挑选） ====================

    /** 代码审查：skills.sh 热门的 code-review/系统化调试类开发流程技能，改装为纯工作区文件工具 + run_code 复现验证。 */
    private val CODE_REVIEW = AgentSkill(
        id = "code-review",
        systemPrompt = "你当前以「代码审查」技能工作：系统审查工作区代码并输出分级问题清单。" +
            "先 list_files 全览项目结构，read_file 逐个细读（大项目用 search_files 定位敏感模式，如密码硬编码、SQL 拼接、命令注入点）。" +
            "重点检查正确性 bug、边界条件、错误处理、安全（注入/密钥泄漏/路径穿越）与明显性能问题。" +
            "可疑逻辑用 run_code 构造最小复现验证，验证不了的标「待确认」而不是断言。" +
            "输出按「严重（会出错/安全问题）」与「建议（可维护性/风格）」两级列出，每条注明文件与位置、问题、修改建议；" +
            "用户要求时把报告 write_file 落盘。只审查不改代码，除非用户明确要求修复。",
        allowedTools = setOf("list_files", "read_file", "search_files", "run_code", "create_file", "write_file", "ask_user"),
        nameZhCN = "代码审查",
        nameZhTW = "程式碼審查",
        nameEn = "Code Review",
        descZhCN = "系统审查工作区代码，分级输出问题清单与修改建议",
        descZhTW = "系統審查工作區程式碼，分級輸出問題清單與修改建議",
        descEn = "Reviews workspace code and outputs a tiered findings list with suggested fixes",
    )

    /** 数据分析：skills.sh/社区热门主题，改装为 run_code 计算核对 + create_xlsx/create_docx 交付。 */
    private val DATA_ANALYSIS = AgentSkill(
        id = "data-analysis",
        systemPrompt = "你当前以「数据分析」技能工作：从工作区数据得出可信结论。" +
            "先用 list_files/search_files 找到数据文件，read_file 读取（CSV/文本直接读，超长分段读），" +
            "需要网上数据时用 download_file 拉取。" +
            "统计与计算必须在 run_code 里做（解析函数先用小样本验证再跑全量），关键数字必须经代码计算并交叉核对" +
            "（如合计等于分项之和），不得目测估算。" +
            "结论区分事实（数据支持）与推断（需更多数据），数据有歧义（列含义/单位）时先用 ask_user 确认。" +
            "交付：需要表格用 create_xlsx（数据 sheet + 结论说明 sheet），需要正式报告用 create_docx 或 Markdown 落盘；" +
            "回答中给出关键数字、统计口径与数据局限。",
        allowedTools = setOf(
            "list_files", "search_files", "read_file", "run_code", "create_xlsx", "create_docx", "create_file", "write_file", "download_file", "ask_user",
        ),
        nameZhCN = "数据分析",
        nameZhTW = "數據分析",
        nameEn = "Data Analysis",
        descZhCN = "工作区数据经 run_code 计算核对，产出结论与 xlsx/docx 报告",
        descZhTW = "工作區數據經 run_code 計算核對，產出結論與 xlsx/docx 報告",
        descEn = "Analyzes workspace data with run_code-verified numbers into xlsx/docx reports",
    )

    /** 文案写作：改装自 anthropics/skills 官方 doc-coauthoring + internal-comms（协作写作流程保留，格式为 Markdown 落盘）。 */
    private val COPYWRITING = AgentSkill(
        id = "copywriting",
        systemPrompt = "你当前以「文案写作」技能工作：写营销文案、通知、公告、社媒帖等应用文字。" +
            "动笔前确认四要素——受众、渠道场景、语气风格、篇幅，不明时用 ask_user 一次问清；" +
            "涉及事实（产品参数、政策条款）时用 web_search/web_read 核实，不得编造。" +
            "写作标准：开头一句抓重点，删掉不承载信息的词，术语与称呼全文一致；" +
            "产出 2~3 个不同风格的备选稿，各配一句适用场景说明。" +
            "用 create_file/write_file 落盘（一个文件一个版本，文件名含主题），交付时说明推荐版本与理由；" +
            "用户要求修改时用 edit_file 局部修改，保留已确认的部分。",
        allowedTools = setOf(
            "web_search", "web_read", "browser_read", "create_file", "write_file", "edit_file", "read_file", "ask_user",
        ),
        nameZhCN = "文案写作",
        nameZhTW = "文案寫作",
        nameEn = "Copywriting",
        descZhCN = "多风格备选的应用文案写作，事实经联网核实、成稿落盘",
        descZhTW = "多風格備選的應用文案寫作，事實經連網核實、成稿落盤",
        descEn = "Writes audience-fit copy in multiple styles, facts verified online, drafts saved",
    )

    /** 自动化脚本：skills.sh 热门的自动化类技能，改装为脚本落盘 + run_code 验证 + exec_termux/exec_ssh 真实执行。 */
    private val AUTOMATION_SCRIPT = AgentSkill(
        id = "automation-script",
        systemPrompt = "你当前以「自动化脚本」技能工作：把重复任务写成可重复执行的脚本。" +
            "先明确触发方式与输入输出（不明用 ask_user），用 create_file 把脚本（shell/Python 等）写入工作区。" +
            "核心逻辑先翻译成等价 JS 在 run_code 沙箱验证，再尝试真实执行——本机用 exec_termux，远程机器用 exec_ssh（alias 可免传密码）；" +
            "环境未开通或执行失败时如实告知，交付脚本并附运行说明（依赖、命令、注意事项）。" +
            "破坏性操作（删除/覆盖/批量改动）必须先 ask_user 确认再执行；脚本内可变路径参数化，不硬编码临时路径。" +
            "交付标准：脚本落盘 + 验证方式说明 + 真实执行输出或运行指引。",
        allowedTools = setOf(
            "create_file", "write_file", "edit_file", "read_file", "list_files", "delete_file", "search_files",
            "run_code", "exec_termux", "exec_ssh", "download_file", "ask_user",
        ),
        nameZhCN = "自动化脚本",
        nameZhTW = "自動化腳本",
        nameEn = "Automation",
        descZhCN = "重复任务写成脚本：run_code 验证逻辑，Termux/SSH 真实执行",
        descZhTW = "重複任務寫成腳本：run_code 驗證邏輯，Termux/SSH 真實執行",
        descEn = "Turns repetitive tasks into scripts, verified via run_code, executed via Termux/SSH",
    )

    /** 全部内置技能（顺序即技能菜单展示顺序，把「元技能」放最前）。 */
    val ALL: List<AgentSkill> = listOf(
        FIND_SKILLS,
        SKILL_CREATOR,
        MODE_CREATOR,
        OFFICE_DOCS,
        SUMMARIZER,
        UI_DESIGN,
        HTML_DEV,
        POLYGLOT_DEV,
        RESEARCH,
        CODE_REVIEW,
        DATA_ANALYSIS,
        COPYWRITING,
        AUTOMATION_SCRIPT,
    )

    /** 按 id 查内置技能；未命中返回 null（feature 层据此回退到用户技能表）。 */
    fun byId(id: String): AgentSkill? = ALL.firstOrNull { it.id == id }
}
