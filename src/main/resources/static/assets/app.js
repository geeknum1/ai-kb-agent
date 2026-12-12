(() => {
    'use strict';

    const $ = (selector, root = document) => root.querySelector(selector);
    const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

    const PAGE_META = {
        overview: { eyebrow: 'WORKBENCH', title: '运营概览' },
        orders: { eyebrow: 'ORDER OPS', title: '订单管理' },
        products: { eyebrow: 'CATALOG', title: '商品库存' },
        customers: { eyebrow: 'CUSTOMER 360', title: '客户档案' },
        aftersale: { eyebrow: 'AFTER SALE', title: '售后工单' },
        approvals: { eyebrow: 'APPROVAL', title: '审批中心' },
        rules: { eyebrow: 'POLICY', title: '业务规则' },
        knowledge: { eyebrow: 'KNOWLEDGE BASE', title: '知识库' },
        apps: { eyebrow: 'APPLICATION', title: '应用管理' },
        hittest: { eyebrow: 'RETRIEVAL DEBUG', title: '命中测试' },
        chat: { eyebrow: 'INTENT ROUTED CHAT', title: '智能问答' },
        stats: { eyebrow: 'GOVERNANCE', title: '运营统计' },
        audit: { eyebrow: 'AUDIT TRAIL', title: '审计日志' },
        users: { eyebrow: 'ACCESS CONTROL', title: '账号管理' }
    };

    const STATUS_MAP = {
        READY: { cls: 'ready', label: '就绪' },
        PENDING: { cls: 'pending', label: '排队中' },
        PARSING: { cls: 'parsing', label: '解析中' },
        FAILED: { cls: 'failed', label: '失败' }
    };

    const TOKEN_KEY = 'kb-agent-token';
    const PROMPT_BUILTIN_VARIABLES = new Set(['question', 'app_name', 'tenant', 'user', 'current_date']);
    const PROMPT_VARIABLE_PATTERN = /^[A-Za-z_][A-Za-z0-9_]{0,63}$/;
    const PROMPT_VARIABLE_VALUE_MAX = 500;
    const PROMPT_VARIABLE_COUNT_MAX = 50;
    const PROMPT_VARIABLE_REF_SOURCE = '\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}';
    const UPLOAD_ALLOWED = /\.(txt|md|markdown|pdf|doc|docx|xlsx|png|jpg|jpeg|bmp|webp)$/i;
    const UPLOAD_MAX_SIZE = 20 * 1024 * 1024;
    const UPLOAD_STATE_TEXT = { pending: '等待', uploading: '上传中', done: '已提交', failed: '失败' };

    const state = {
        token: '',
        authUser: null,
        user: '',
        tenant: '',
        page: 'overview',
        docs: [],
        stats: null,
        chatSession: sessionId('kb'),
        chatMode: 'kb',
        chatSessions: { kb: '', agent: '' },
        chatParsing: null,
        uploadQueue: [],
        uploading: false,
        polling: null,
        kbs: [],
        currentKbId: null,
        apps: [],
        users: { page: 1, size: 10, keyword: '', tenantId: '', role: '', status: '', records: [], total: 0 },
        audit: { page: 1, size: 20, action: '', userId: '', success: '', from: '', to: '', keyword: '', records: [], total: 0, actions: [] },
        chatting: { chat: false },
        commerce: {
            summary: null,
            orders: [],
            products: [],
            customers: [],
            afterSales: [],
            approvals: [],
            rules: [],
            orderFilter: { keyword: '', status: '' },
            afterSaleStatus: '',
            approvalStatus: '',
            agentOrder: '',
            seq: { orders: 0, products: 0, customers: 0, afterSales: 0, approvals: 0, rules: 0, summary: 0 }
        }
    };

    let uiBound = false;
    let healthTimer = null;

    /* ---------------- 初始化 ---------------- */
    function init() {
        bindLogin();
        bindModalDismiss();
        const token = localStorage.getItem(TOKEN_KEY);
        if (!token) {
            showLogin();
            return;
        }
        state.token = token;
        api('/api/auth/me')
            .then(user => enterApp(user))
            .catch(() => {
                clearToken();
                showLogin();
            });
        // 运营统计页停留时每 30s 刷新一次，避免长时间看到陈旧数字
        setInterval(() => {
            if (state.page === 'stats' && state.token) { loadStats(); }
        }, 30000);
    }

    // 弹窗统一关闭方式：Esc、点击遮罩、右上角 X
    function bindModalDismiss() {
        const host = $('#modalHost');
        if (!host) return;
        host.addEventListener('mousedown', event => {
            if (event.target === host) closeModal();
        });
        document.addEventListener('keydown', event => {
            if (event.key !== 'Escape') return;
            if (host.classList.contains('hidden')) return;
            closeModal();
        });
    }

    function bindLogin() {
        $('#loginForm').addEventListener('submit', async event => {
            event.preventDefault();
            const username = $('#loginUser').value.trim();
            const password = $('#loginPass').value;
            const errorHost = $('#loginError');
            const button = $('#loginBtn');
            errorHost.textContent = '';
            if (!username || !password) {
                errorHost.textContent = '请输入账号和密码';
                return;
            }
            button.disabled = true;
            try {
                const data = await api('/api/auth/login', {
                    method: 'POST',
                    body: { username, password },
                    skipAuth: true
                });
                state.token = data.token;
                localStorage.setItem(TOKEN_KEY, data.token);
                $('#loginPass').value = '';
                enterApp(data.user);
            } catch (error) {
                errorHost.textContent = error.message;
            } finally {
                button.disabled = false;
            }
        });
    }

    function enterApp(user) {
        state.authUser = user;
        state.user = user.username;
        state.tenant = user.tenantId;
        state.chatMode = 'kb';
        state.chatSessions.kb = loadChatSession(user.username, 'kb');
        state.chatSessions.agent = loadChatSession(user.username, 'agent');
        state.chatSession = state.chatSessions.kb;
        persistChatSession();
        $('#loginGate').classList.add('hidden');
        renderContext();
        renderAccount();
        renderAgentContext();
        $('#navUsers').classList.toggle('hidden', user.role !== 'ADMIN');
        ['#appCreateBtn', '#kbCreateBtn'].forEach(selector => {
            const element = $(selector);
            if (element) { element.classList.toggle('hidden', user.role !== 'ADMIN'); }
        });
        $('#chatSession').textContent = 'SESSION ' + shortId(state.chatSession);
        setChatMode('kb', { silent: true });
        if (!uiBound) {
            bindNavigation();
            bindCommon();
            bindKnowledge();
            bindApps();
            bindHitTest();
            bindChat();
            bindStats();
            bindUsers();
            bindAudit();
            bindCommerce();
            uiBound = true;
        }
        if (!healthTimer) {
            checkHealth();
            healthTimer = setInterval(checkHealth, 20000);
        }
        navigate('overview');
    }

    function showLogin() {
        $('#loginGate').classList.remove('hidden');
        $('#settingsPop').classList.add('hidden');
        setTimeout(() => $('#loginUser').focus(), 60);
    }

    function clearToken() {
        state.token = '';
        state.authUser = null;
        localStorage.removeItem(TOKEN_KEY);
    }

    function sessionId(mode) {
        const raw = (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random())
            .replace(/-/g, '').slice(0, 16);
        return (mode ? mode + '-' : '') + raw;
    }

    function shortId(id) {
        return id.length > 10 ? id.slice(0, 8) + '…' : id;
    }

    function renderContext() {
        $('#contextLabel').textContent = state.tenant && state.user
            ? `${state.tenant} · ${state.user}`
            : '未登录';
    }

    function renderAccount() {
        const user = state.authUser || {};
        $('#accountUser').textContent = user.username || '—';
        $('#accountTenant').textContent = user.tenantId || '—';
        $('#accountRole').textContent = user.role || '—';
    }

    /* ---------------- 导航 ---------------- */
    function bindNavigation() {
        $$('.nav-item').forEach(item => {
            item.addEventListener('click', () => navigate(item.dataset.page));
        });
        $$('[data-goto]').forEach(btn => {
            btn.addEventListener('click', () => navigate(btn.dataset.goto));
        });
        $('#refreshBtn').addEventListener('click', () => refreshPage());
    }

    function navigate(page) {
        if (!PAGE_META[page]) { return; }
        state.page = page;
        $$('.nav-item').forEach(item => item.classList.toggle('active', item.dataset.page === page));
        $$('.page').forEach(section => section.classList.toggle('active', section.id === 'page-' + page));
        $('#pageEyebrow').textContent = PAGE_META[page].eyebrow;
        $('#pageTitle').textContent = PAGE_META[page].title;
        $('.main').scrollTo({ top: 0, behavior: 'smooth' });
        refreshPage();
    }

    function refreshPage() {
        switch (state.page) {
            case 'overview':
                loadWorkbench();
                break;
            case 'orders':
                loadOrders();
                break;
            case 'products':
                loadProducts();
                break;
            case 'customers':
                loadCustomers();
                break;
            case 'aftersale':
                loadAfterSales();
                break;
            case 'approvals':
                loadApprovals();
                break;
            case 'rules':
                loadRules();
                break;
            case 'knowledge':
                loadKbs().then(() => loadDocs());
                break;
            case 'apps':
                loadApps();
                break;
            case 'hittest':
                loadHitOptions();
                break;
            case 'chat':
                loadChatApps();
                renderAgentContext();
                break;
            case 'stats':
                loadStats();
                break;
            case 'audit':
                loadAudit();
                break;
            case 'users':
                loadUsers();
                break;
            default:
                break;
        }
    }

    /* ---------------- 通用交互 ---------------- */
    function bindCommon() {
        $('#contextChip').addEventListener('click', event => {
            event.stopPropagation();
            const pop = $('#settingsPop');
            const opening = pop.classList.contains('hidden');
            renderAccount();
            pop.classList.toggle('hidden', !opening);
        });
        document.addEventListener('click', event => {
            const pop = $('#settingsPop');
            if (!pop.classList.contains('hidden') && !pop.contains(event.target)) {
                pop.classList.add('hidden');
            }
        });
        $('#settingsCancel').addEventListener('click', () => $('#settingsPop').classList.add('hidden'));
        $('#logoutBtn').addEventListener('click', () => {
            clearToken();
            $('#settingsPop').classList.add('hidden');
            showLogin();
            toast('已退出登录');
        });
        $('#modalClose').addEventListener('click', closeModal);
        $('#modalHost').addEventListener('click', event => {
            if (event.target === $('#modalHost')) { closeModal(); }
        });
        document.addEventListener('keydown', event => {
            if (event.key === 'Escape') {
                closeModal();
                $('#settingsPop').classList.add('hidden');
            }
        });
    }

    /* ---------------- 健康检查 ---------------- */
    async function checkHealth() {
        const dot = $('#statusDot');
        const started = performance.now();
        try {
            await api('/api/ping', { admin: false });
            const ms = Math.round(performance.now() - started);
            dot.classList.remove('offline');
            dot.classList.add('online');
            $('#statusText').textContent = '服务在线';
            $('#statusSub').textContent = `API ${ms}ms`;
        } catch (error) {
            dot.classList.remove('online');
            dot.classList.add('offline');
            $('#statusText').textContent = '服务离线';
            $('#statusSub').textContent = '请检查后端进程';
        }
    }

    /* ---------------- 请求封装 ---------------- */
    async function api(path, options = {}) {
        const { skipAuth = false, ...rest } = options;
        const headers = Object.assign({}, rest.headers || {});
        let body = rest.body;
        if (body && typeof body !== 'string' && !(body instanceof FormData)) {
            headers['Content-Type'] = 'application/json; charset=utf-8';
            body = JSON.stringify(body);
        }
        if (state.token && !skipAuth) {
            headers['Authorization'] = 'Bearer ' + state.token;
        }
        const response = await fetch(path, Object.assign({}, rest, { headers, body }));
        const text = await response.text();
        let payload = {};
        if (text) {
            try {
                payload = JSON.parse(text);
            } catch (ignored) {
                throw new Error('响应解析失败');
            }
        }
        if (response.status === 401 && !skipAuth) {
            clearToken();
            showLogin();
            throw new Error(payload.message || '登录已过期，请重新登录');
        }
        if (!response.ok) {
            throw new Error(payload.message || `HTTP ${response.status}`);
        }
        if (payload.code !== 200) {
            throw new Error(payload.message || '请求失败');
        }
        return payload.data;
    }

    /* ---------------- 知识库 ---------------- */
    function bindKnowledge() {
        const dropzone = $('#dropzone');
        const input = $('#fileInput');
        const pickBtn = $('#pickFileBtn');
        const pick = () => {
            if (state.uploading) {
                toast('正在入库，请等待当前批次结束', 'info');
                return;
            }
            input.click();
        };

        // input 已移出 dropzone；这里再加一层防护，避免「点击 input → 冒泡回 dropzone → 再次打开对话框」的递归
        input.addEventListener('click', event => event.stopPropagation());
        dropzone.addEventListener('click', event => {
            if (event.target === input || (pickBtn && pickBtn.contains(event.target))) {
                return;
            }
            pick();
        });
        if (pickBtn) {
            pickBtn.addEventListener('click', event => {
                event.preventDefault();
                event.stopPropagation();
                pick();
            });
        }
        dropzone.addEventListener('keydown', event => {
            if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault();
                pick();
            }
        });
        ['dragenter', 'dragover'].forEach(name => dropzone.addEventListener(name, event => {
            event.preventDefault();
            dropzone.classList.add('dragover');
        }));
        ['dragleave', 'drop'].forEach(name => dropzone.addEventListener(name, event => {
            event.preventDefault();
            dropzone.classList.remove('dragover');
        }));
        dropzone.addEventListener('drop', event => {
            addFiles(event.dataTransfer.files);
        });

        // 拖歪了落到页面其它位置时，浏览器默认会直接打开文件、把当前页面顶掉；
        // 这里统一拦下，落在知识库页就按上传处理，其它页只提示不吞文件。
        const hasFiles = event => Array.prototype.includes.call(
            event.dataTransfer ? event.dataTransfer.types || [] : [], 'Files');
        ['dragenter', 'dragover'].forEach(name => window.addEventListener(name, event => {
            if (hasFiles(event)) { event.preventDefault(); }
        }));
        window.addEventListener('drop', event => {
            if (!hasFiles(event)) { return; }
            event.preventDefault();
            if (state.page !== 'knowledge') {
                toast('请到「知识库」页面上传文档', 'info');
                return;
            }
            addFiles(event.dataTransfer.files);
        });
        input.addEventListener('change', () => {
            addFiles(input.files);
            input.value = '';
        });

        $('#upCancel').addEventListener('click', resetUpload);
        $('#upBtn').addEventListener('click', uploadFiles);
        $('#upList').addEventListener('click', event => {
            const target = event.target.closest('[data-remove]');
            if (!target || state.uploading) { return; }
            state.uploadQueue.splice(Number(target.dataset.remove), 1);
            renderUploadQueue();
        });
        $('#docRefresh').addEventListener('click', () => loadDocs(true));

        $('#kbSelect').addEventListener('change', event => {
            state.currentKbId = event.target.value ? Number(event.target.value) : null;
            renderKbMeta();
            resetUpload();
            loadDocs();
        });
        $('#kbCreateBtn').addEventListener('click', createKb);
    }

    async function loadChatApps() {
        if (!state.apps.length) {
            try {
                state.apps = await api('/api/apps') || [];
            } catch (error) {
                state.apps = [];
            }
        }
        ['chatApp'].forEach(id => {
            const select = $('#' + id);
            if (!select) { return; }
            const current = select.value;
            select.innerHTML = '<option value="">默认配置</option>' + state.apps
                .filter(app => app.status !== false)
                .map(app => `<option value="${app.id}">${escapeHtml(app.name)}</option>`).join('');
            select.value = current;
        });
    }

    function isAdmin() {
        return Boolean(state.authUser && state.authUser.role === 'ADMIN');
    }

    function currentKbName() {
        const kb = state.kbs.find(item => item.id === state.currentKbId);
        return kb ? kb.name : '默认知识库';
    }

    async function loadKbs() {
        try {
            state.kbs = await api('/api/kb') || [];
        } catch (error) {
            toast(error.message, 'error');
            state.kbs = [];
        }
        if (!state.kbs.some(kb => kb.id === state.currentKbId)) {
            state.currentKbId = state.kbs.length ? state.kbs[0].id : null;
        }
        renderKbOptions();
        renderKbMeta();
    }

    function renderKbOptions() {
        const select = $('#kbSelect');
        if (!select) { return; }
        select.innerHTML = state.kbs.length
            ? state.kbs.map(kb => `<option value="${kb.id}">${escapeHtml(kb.name)}</option>`).join('')
            : '<option value="">默认知识库</option>';
        if (state.currentKbId != null) {
            select.value = String(state.currentKbId);
        }
    }

    function renderKbMeta() {
        const host = $('#kbMeta');
        if (!host) { return; }
        const kb = state.kbs.find(item => item.id === state.currentKbId);
        host.textContent = kb ? `${kb.docCount} 文档 · ${kb.chunkCount} 切片` : '未选择知识库';
    }

    function createKb() {
        $('#modalTitle').textContent = '新建知识库';
        $('#modalBody').innerHTML = `
            <form class="form-grid" id="kbForm">
                <label class="form-field"><span>名称</span><input name="name" maxlength="128" placeholder="例如：产品手册" required></label>
                <label class="form-field"><span>描述</span><input name="description" maxlength="512" placeholder="可选"></label>
                <div class="form-actions">
                    <button class="btn ghost small" type="button" data-cancel>取消</button>
                    <button class="btn primary small" type="submit">创建</button>
                </div>
            </form>`;
        showModal();
        $('#kbForm [data-cancel]').addEventListener('click', closeModal);
        $('#kbForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = new FormData(event.target);
            try {
                const kb = await api('/api/kb', {
                    method: 'POST',
                    body: { name: String(form.get('name')).trim(), description: String(form.get('description') || '').trim() }
                });
                toast('知识库已创建', 'gold');
                closeModal();
                await loadKbs();
                state.currentKbId = kb.id;
                renderKbOptions();
                renderKbMeta();
                loadDocs();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    function addFiles(fileList) {
        if (!fileList || !fileList.length) { return; }
        let skipped = 0;
        Array.from(fileList).forEach(file => {
            if (!UPLOAD_ALLOWED.test(file.name) || file.size > UPLOAD_MAX_SIZE) {
                skipped++;
                return;
            }
            // 服务端按同名覆盖，队列内同名文件只保留第一个
            const duplicate = state.uploadQueue.some(item => item.file.name === file.name);
            if (duplicate) {
                skipped++;
                return;
            }
            state.uploadQueue.push({ file, status: 'pending', message: '' });
        });
        if (skipped) {
            toast(`已跳过 ${skipped} 个文件：格式不支持、超过 20MB 或在队列中重复`, 'error');
        }
        renderUploadQueue();
        // 选完文件就把队列滚进视野，避免用户以为「点了没反应」
        const meta = $('#uploadMeta');
        if (meta && !meta.classList.contains('hidden')) {
            meta.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
        }
        // 选好即入库：少一步点击就少一类「上传没反应」的误解；失败项仍可手动重试
        if (!state.uploading && state.uploadQueue.some(item => item.status === 'pending')) {
            uploadFiles();
        }
    }

    function renderUploadQueue() {
        const queue = state.uploadQueue;
        const meta = $('#uploadMeta');
        if (!queue.length) {
            meta.classList.add('hidden');
            $('#upList').innerHTML = '';
            return;
        }
        meta.classList.remove('hidden');
        $('#upTenant').textContent = state.tenant;
        const kbLabel = $('#upKb');
        if (kbLabel) { kbLabel.textContent = currentKbName(); }
        const totalSize = queue.reduce((sum, item) => sum + item.file.size, 0);
        $('#upCount').textContent = `${queue.length} 个文件 · ${formatSize(totalSize)}`;
        $('#upList').innerHTML = queue.map((item, index) => {
            const tip = item.message ? ` title="${escapeHtml(item.message)}"` : '';
            return `<li class="upload-item">
                <span class="file-name"${tip}>${escapeHtml(item.file.name)}</span>
                <span class="file-size">${formatSize(item.file.size)}</span>
                <span class="upload-state ${item.status}">${UPLOAD_STATE_TEXT[item.status] || item.status}</span>
                ${state.uploading ? '' : `<button class="mini-btn danger" type="button" data-remove="${index}">移除</button>`}
            </li>`;
        }).join('');
        const remaining = queue.filter(item => item.status !== 'done').length;
        const button = $('#upBtn');
        button.disabled = state.uploading || remaining === 0;
        button.textContent = remaining === 0 ? '已全部提交' : `开始入库（${remaining}）`;
    }

    function resetUpload() {
        if (state.uploading) { return; }
        state.uploadQueue = [];
        $('#fileInput').value = '';
        renderUploadQueue();
    }

    async function uploadFiles() {
        const targets = state.uploadQueue.filter(item => item.status !== 'done');
        if (!targets.length || state.uploading) { return; }
        state.uploading = true;
        renderUploadQueue();
        let success = 0;
        let failed = 0;
        for (let index = 0; index < targets.length; index++) {
            const item = targets[index];
            item.status = 'uploading';
            item.message = '';
            renderUploadQueue();
            const button = $('#upBtn');
            button.disabled = true;
            button.textContent = `上传中 ${index + 1}/${targets.length}`;
            const form = new FormData();
            form.append('file', item.file);
            if (state.currentKbId != null) { form.append('kbId', state.currentKbId); }
            try {
                await api('/api/doc/upload', { method: 'POST', body: form });
                item.status = 'done';
                item.message = '已提交，进入异步解析';
                success++;
            } catch (error) {
                item.status = 'failed';
                item.message = error.message || '上传失败';
                failed++;
            }
            renderUploadQueue();
        }
        state.uploading = false;
        renderUploadQueue();
        if (success) {
            toast(`已提交 ${success} 个文件，正在异步解析`, 'gold');
            await loadDocs();
            schedulePoll();
        }
        if (failed) {
            toast(`${failed} 个文件上传失败，可点击重试`, 'error');
        }
        // 成功的条目 2 秒后自动移出队列，让上传卡片回到初始态；失败项留着方便重试
        if (success && !failed) {
            setTimeout(() => {
                if (state.uploading) { return; }
                state.uploadQueue = state.uploadQueue.filter(item => item.status !== 'done');
                renderUploadQueue();
            }, 2000);
        }
    }

    async function loadDocs(spin) {
        try {
            const scoped = state.page === 'knowledge' && state.currentKbId != null;
            const docs = await api(scoped ? `/api/doc/list?kbId=${state.currentKbId}` : '/api/doc/list');
            state.docs = docs || [];
            renderDocs();
            renderOverviewKpis();
            const busy = state.docs.some(doc => doc.status === 'PENDING' || doc.status === 'PARSING');
            if (busy) { schedulePoll(); }
        } catch (error) {
            if (spin) { toast(error.message, 'error'); }
        }
    }

    function schedulePoll() {
        if (state.polling) { return; }
        state.polling = setTimeout(() => {
            state.polling = null;
            loadDocs();
        }, 1600);
    }

    function statusChip(status) {
        const info = STATUS_MAP[status] || { cls: '', label: status || 'UNKNOWN' };
        return `<span class="status-chip ${info.cls}">${info.label}</span>`;
    }

    function renderDocs() {
        const host = $('#docTable');
        if (!host) { return; }
        $('#docCount').textContent = state.docs.length;
        if (!state.docs.length) {
            host.innerHTML = '<div class="empty-hint">当前租户还没有文档，先上传一份资料开始构建知识库。</div>';
            return;
        }
        const rows = state.docs.map(doc => {
            const ext = (doc.fileType || 'doc').toUpperCase().slice(0, 4);
            return `
                <div class="doc-row" data-id="${doc.id}">
                    <div class="doc-name">
                        <span class="file-badge">${escapeHtml(ext)}</span>
                        <div style="min-width:0">
                            <b title="${escapeHtml(doc.fileName)}">${escapeHtml(doc.fileName)}</b>
                            <small>${formatSize(doc.fileSize)} · ${formatTime(doc.createTime)}</small>
                            ${doc.status === 'FAILED' && doc.errorMessage
                                ? `<small class="doc-error" title="${escapeHtml(doc.errorMessage)}">${escapeHtml(doc.errorMessage.slice(0, 60))}</small>`
                                : ''}
                        </div>
                    </div>
                    <div>${statusChip(doc.status)}</div>
                    <div class="doc-meta">${doc.chunkCount ?? 0}</div>
                    <div class="doc-meta">${escapeHtml(doc.tenantId || '—')}</div>
                    <div class="row-actions">
                        <button class="mini-btn" data-action="chunks">切片</button>
                        <button class="mini-btn" data-action="reparse">重解析</button>
                        <button class="mini-btn danger" data-action="delete">删除</button>
                    </div>
                </div>`;
        }).join('');
        host.innerHTML = `
            <div class="doc-head">
                <span>文档</span><span>状态</span><span>切片</span><span>租户</span><span style="text-align:right">操作</span>
            </div>${rows}`;
        $$('#docTable [data-action]').forEach(button => {
            button.addEventListener('click', event => {
                const row = event.target.closest('.doc-row');
                const doc = state.docs.find(item => String(item.id) === row.dataset.id);
                if (!doc) { return; }
                const action = button.dataset.action;
                if (action === 'chunks') { openChunks(doc); }
                if (action === 'reparse') { reparseDoc(doc); }
                if (action === 'delete') { deleteDoc(doc); }
            });
        });
    }

    function renderOverviewDocs() {
        const host = $('#overviewDocs');
        if (!host) { return; }
        if (!state.docs.length) {
            host.innerHTML = '<div class="empty-hint">还没有文档，去知识库上传第一份资料。</div>';
            return;
        }
        host.innerHTML = state.docs.slice(0, 4).map(doc => `
            <div class="mini-doc">
                <span class="file-badge">${escapeHtml((doc.fileType || 'doc').toUpperCase().slice(0, 4))}</span>
                <div style="min-width:0">
                    <b title="${escapeHtml(doc.fileName)}">${escapeHtml(doc.fileName)}</b>
                    <small>${doc.chunkCount ?? 0} 切片 · ${escapeHtml(doc.status)}</small>
                </div>
                ${statusChip(doc.status)}
            </div>`).join('');
    }

    async function openChunks(doc) {
        showModal();
        await renderChunksModal(doc);
    }

    async function renderChunksModal(doc) {
        $('#modalTitle').textContent = `${doc.fileName} · 切片治理`;
        $('#modalBody').innerHTML = '<div class="empty-hint">加载切片中…</div>';
        let chunks = [];
        try {
            chunks = await api(`/api/doc/${doc.id}/chunks`);
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        if (!chunks.length) {
            $('#modalBody').innerHTML = '<div class="empty-hint">这篇文档没有可展示的切片。</div>';
            return;
        }
        $('#modalBody').innerHTML = chunks.map(chunk => `
            <div class="chunk-item${chunk.enabled ? '' : ' chunk-off'}" data-chunk="${chunk.id}">
                <div class="chunk-head">
                    <b>#${String(chunk.chunkIndex + 1).padStart(2, '0')} · ${escapeHtml(chunk.sectionTitle || '正文')}</b>
                    <span>${chunk.length} 字 · ${chunk.enabled ? '启用中' : '已停用'}</span>
                </div>
                <div class="chunk-text">${escapeHtml(chunk.content || chunk.preview || '')}</div>
                <div class="chunk-actions">
                    <button class="mini-btn" data-op="edit">编辑</button>
                    <button class="mini-btn" data-op="toggle">${chunk.enabled ? '停用' : '启用'}</button>
                </div>
            </div>`).join('');

        $$('#modalBody .chunk-item').forEach(item => {
            const chunk = chunks.find(c => String(c.id) === item.dataset.chunk);
            if (!chunk) { return; }
            item.querySelector('[data-op="edit"]').addEventListener('click', () => startChunkEdit(item, chunk));
            item.querySelector('[data-op="toggle"]').addEventListener('click', () => toggleChunk(chunk, doc));
        });
    }

    function startChunkEdit(item, chunk) {
        const textHost = item.querySelector('.chunk-text');
        const actions = item.querySelector('.chunk-actions');
        textHost.innerHTML = '<textarea class="chunk-editor" rows="6"></textarea>';
        const textarea = textHost.querySelector('textarea');
        textarea.value = chunk.content || '';
        textarea.focus();
        actions.innerHTML = '<button class="mini-btn" data-op="save">保存</button><button class="mini-btn" data-op="cancel">取消</button>';
        actions.querySelector('[data-op="cancel"]').addEventListener('click', () => renderChunksModalByDocId(chunk.docId));
        actions.querySelector('[data-op="save"]').addEventListener('click', async () => {
            try {
                await api(`/api/doc/chunk/${chunk.id}`, { method: 'PUT', body: { content: textarea.value } });
                toast('切片已更新并重建向量', 'gold');
                renderChunksModalByDocId(chunk.docId);
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    function renderChunksModalByDocId(docId) {
        const doc = state.docs.find(item => String(item.id) === String(docId));
        if (doc) { renderChunksModal(doc); }
    }

    async function toggleChunk(chunk, doc) {
        try {
            await api(`/api/doc/chunk/${chunk.id}/status`, { method: 'PUT', body: { enabled: !chunk.enabled } });
            toast(chunk.enabled ? '切片已停用，已移出检索' : '切片已启用，已重建向量', 'gold');
            renderChunksModal(doc);
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    /* ---------------- 应用管理 ---------------- */
    function bindApps() {
        $('#appCreateBtn').addEventListener('click', () => openAppEditor(null));
    }

    async function loadApps(spin) {
        try {
            state.apps = await api('/api/apps?includeDisabled=true') || [];
            renderApps();
        } catch (error) {
            if (spin !== false) { toast(error.message, 'error'); }
        }
    }

    function kbNames(kbIds) {
        if (!kbIds || !kbIds.length) { return '全部知识库'; }
        return kbIds.map(id => {
            const kb = state.kbs.find(item => item.id === id);
            return kb ? kb.name : '#' + id;
        }).join('、');
    }

    function renderApps() {
        const host = $('#appTable');
        if (!host) { return; }
        $('#appCount').textContent = state.apps.length;
        if (!state.apps.length) {
            host.innerHTML = '<div class="empty-hint">还没有应用配置，新建一个应用来绑定 prompt 与检索参数。</div>';
            return;
        }
        const rows = state.apps.map(app => `
            <div class="app-row" data-id="${app.id}">
                <div class="app-name">
                    <b>${escapeHtml(app.name)} <em class="app-version">v${app.version}</em></b>
                    <small>${escapeHtml(app.description || '未填写描述')}</small>
                </div>
                <div class="app-kb">${escapeHtml(kbNames(app.kbIds))}</div>
                <div class="app-params">
                    topK ${app.topK} · 阈值 ${app.minScore} · ${app.hybridEnabled ? '混合检索' : '向量检索'} · 权重 ${app.semanticWeight}/${app.lexicalWeight}<br>
                    日请求 ${app.dailyRequestLimit || '默认'} · 日 Token ${app.dailyTokenLimit || '默认'}
                </div>
                <div><span class="status-chip ${app.status ? 'ready' : 'failed'}">${app.status ? 'ENABLED' : 'DISABLED'}</span></div>
                <div class="app-actions">
                    ${isAdmin() ? `
                    <button class="mini-btn" data-op="edit">编辑</button>
                    <button class="mini-btn" data-op="toggle">${app.status ? '停用' : '启用'}</button>
                    <button class="mini-btn danger" data-op="delete">删除</button>` : '<span class="muted">只读</span>'}
                </div>
            </div>`).join('');
        host.innerHTML = `
            <div class="app-head"><span>应用</span><span>知识库</span><span>检索参数</span><span>状态</span><span style="text-align:right">操作</span></div>
            ${rows}`;
        $$('#appTable [data-op]').forEach(button => {
            button.addEventListener('click', event => {
                const row = event.target.closest('.app-row');
                const app = state.apps.find(item => String(item.id) === row.dataset.id);
                if (!app) { return; }
                if (button.dataset.op === 'edit') { openAppEditor(app); }
                if (button.dataset.op === 'toggle') { toggleAppStatus(app); }
                if (button.dataset.op === 'delete') { deleteApp(app); }
            });
        });
    }

    async function openAppEditor(app) {
        if (!state.kbs.length) { await loadKbs(); }
        const data = app || {
            name: '', description: '', systemPrompt: '', topK: 5, minScore: 0.1, recallTopN: 20,
            hybridEnabled: true, semanticWeight: 0.45, lexicalWeight: 0.55,
            dailyRequestLimit: null, dailyTokenLimit: null,
            kbIds: state.currentKbId != null ? [state.currentKbId] : []
        };
        const checkedKbs = new Set(data.kbIds || []);
        const allowedTools = Array.isArray(data.toolNames) && data.toolNames.length
            ? new Set(data.toolNames)
            : new Set(AGENT_TOOLS.map(tool => tool.name));
        const checkedTools = allowedTools;
        $('#modalTitle').textContent = app ? '编辑应用' : '新建应用';
        $('#modalBody').innerHTML = `
            <form class="form-grid" id="appForm">
                <div class="form-row two">
                    <label class="form-field"><span>应用名称</span><input name="name" maxlength="128" required value="${escapeHtml(data.name)}"></label>
                    <label class="form-field"><span>描述</span><input name="description" maxlength="512" value="${escapeHtml(data.description || '')}"></label>
                </div>
                ${app ? `<label class="form-field"><span>API Key（已脱敏）</span><input readonly value="${escapeHtml(data.apiKey || '')}"></label>` : ''}
                <label class="form-field"><span>System Prompt</span><textarea name="systemPrompt" rows="4" placeholder="留空使用系统默认 prompt">${escapeHtml(data.systemPrompt || '')}</textarea></label>
                <label class="form-field">
                    <span>Prompt 变量（每行 key=value）</span>
                    <textarea name="promptVariables" rows="3" maxlength="20000" placeholder="brand=Mucha&#10;tone=简洁专业">${escapeHtml(formatVariables(data.promptVariables))}</textarea>
                    <small class="muted var-counter" id="varCounter">已配置 0 个变量</small>
                    <small class="muted">内置变量：{{question}} · {{app_name}} · {{tenant}} · {{user}} · {{current_date}}</small>
                </label>
                <div class="form-row four">
                    <label class="form-field"><span>Top K</span><input name="topK" type="number" min="1" max="20" value="${data.topK}"></label>
                    <label class="form-field"><span>最低分</span><input name="minScore" type="number" step="0.01" min="0" max="1" value="${data.minScore}"></label>
                    <label class="form-field"><span>召回条数</span><input name="recallTopN" type="number" min="1" max="200" value="${data.recallTopN}"></label>
                    <label class="form-field check"><input name="hybridEnabled" type="checkbox" ${data.hybridEnabled ? 'checked' : ''}><span>混合检索</span></label>
                </div>
                <div class="form-row two">
                    <label class="form-field"><span>语义权重</span><input name="semanticWeight" type="number" step="0.05" min="0" max="1" value="${data.semanticWeight}"></label>
                    <label class="form-field"><span>词面权重</span><input name="lexicalWeight" type="number" step="0.05" min="0" max="1" value="${data.lexicalWeight}"></label>
                </div>
                <div class="form-row two">
                    <label class="form-field"><span>每日请求上限</span><input name="dailyRequestLimit" type="number" min="0" placeholder="留空沿用全局配额" value="${data.dailyRequestLimit || ''}"></label>
                    <label class="form-field"><span>每日 Token 上限</span><input name="dailyTokenLimit" type="number" min="0" placeholder="留空沿用全局配额" value="${data.dailyTokenLimit || ''}"></label>
                </div>
                <div class="form-field">
                    <span>绑定知识库</span>
                    <div class="kb-checks">
                        ${state.kbs.map(kb => `<label class="kb-check"><input type="checkbox" name="kbIds" value="${kb.id}" ${checkedKbs.has(kb.id) ? 'checked' : ''}><span>${escapeHtml(kb.name)}</span></label>`).join('') || '<span class="muted">暂无知识库</span>'}
                    </div>
                    <small class="muted">不勾选表示检索租户下全部知识库</small>
                </div>
                <div class="form-field">
                    <span>业务工具（Agent 可调用的动作）</span>
                    <div class="kb-checks">
                        ${AGENT_TOOLS.map(tool => `<label class="kb-check"><input type="checkbox" name="toolNames" value="${tool.name}" ${checkedTools.has(tool.name) ? 'checked' : ''}><span>${tool.label}${tool.write ? ' · 写操作' : ''}</span></label>`).join('')}
                    </div>
                    <small class="muted">取消勾选后 Agent 将无法调用该工具；全部不勾选表示不限制（历史行为）</small>
                </div>
                <div class="form-actions">
                    ${app ? `<button class="btn ghost small history-btn" type="button" data-history>版本历史（v${data.version}）</button>
                    <button class="btn ghost small" type="button" data-rotate>轮换 API Key</button>
                    <button class="btn ghost small" type="button" data-test>去测试</button>` : ''}
                    <button class="btn ghost small" type="button" data-cancel>取消</button>
                    <button class="btn primary small" type="submit">保存</button>
                </div>
            </form>`;
        showModal();
        $('#appForm [data-cancel]').addEventListener('click', closeModal);
        const historyBtn = $('#appForm [data-history]');
        if (historyBtn) {
            historyBtn.addEventListener('click', () => openAppVersions(app));
        }
        const rotateBtn = $('#appForm [data-rotate]');
        if (rotateBtn) {
            rotateBtn.addEventListener('click', () => rotateAppKey(app));
        }
        const testBtn = $('#appForm [data-test]');
        if (testBtn) {
            testBtn.addEventListener('click', async () => {
                closeModal();
                setChatMode('kb');
                navigate('chat');
                try {
                    if (!state.apps.length) { await loadChatApps(); }
                } catch (ignored) { /* 允许不选应用直接测试 */ }
                const select = $('#chatApp');
                if (select) {
                    select.value = String(app.id);
                    if (!select.value) { toast('应用列表尚未刷新，请在提问框上方手动选择', 'error'); }
                }
                state.chatAppId = app.id;
                toast('已切换到「' + (app.name || '当前应用') + '」，可直接提问测试', 'gold');
                const input = $('#chatInput');
                if (input) { input.focus(); }
            });
        }
        const variableInput = $('#appForm [name="promptVariables"]');
        const variableCounter = $('#varCounter');
        const refreshVariableCounter = () => {
            if (!variableInput || !variableCounter) { return; }
            const parsed = parseVariables(variableInput.value);
            const count = Object.keys(parsed.variables).length;
            variableCounter.textContent = `已配置 ${count} 个变量`
                + (parsed.errors.length ? ` · ${parsed.errors.length} 处格式问题` : '');
            variableCounter.classList.toggle('warn', parsed.errors.length > 0);
        };
        if (variableInput) {
            variableInput.addEventListener('input', refreshVariableCounter);
            refreshVariableCounter();
        }
        $('#appForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = event.target;
            const fd = new FormData(form);
            const num = (value) => {
                if (value === null || String(value).trim() === '') { return null; }
                const parsed = Number(value);
                return Number.isNaN(parsed) ? null : parsed;
            };
            const systemPrompt = String(fd.get('systemPrompt') || '');
            const parsedVariables = parseVariables(fd.get('promptVariables'));
            if (parsedVariables.errors.length) {
                toast(parsedVariables.errors[0], 'error');
                return;
            }
            const missingVariables = undefinedPromptVariables(systemPrompt, parsedVariables.variables);
            if (missingVariables.length) {
                toast('Prompt 中引用了未定义变量：' + missingVariables.join('、'), 'error');
                return;
            }
            const body = {
                name: String(fd.get('name')).trim(),
                description: String(fd.get('description') || '').trim(),
                systemPrompt,
                promptVariables: parsedVariables.variables,
                topK: num(fd.get('topK')),
                minScore: num(fd.get('minScore')),
                recallTopN: num(fd.get('recallTopN')),
                hybridEnabled: form.querySelector('[name="hybridEnabled"]').checked,
                semanticWeight: num(fd.get('semanticWeight')),
                lexicalWeight: num(fd.get('lexicalWeight')),
                kbIds: fd.getAll('kbIds').map(Number),
                toolNames: fd.getAll('toolNames'),
                dailyRequestLimit: num(fd.get('dailyRequestLimit')),
                dailyTokenLimit: num(fd.get('dailyTokenLimit'))
            };
            try {
                if (app) {
                    await api(`/api/apps/${app.id}`, { method: 'PUT', body });
                } else {
                    await api('/api/apps', { method: 'POST', body });
                }
                toast('应用已保存', 'gold');
                closeModal();
                loadApps();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    async function rotateAppKey(app) {
        const ok = await confirmDialog('轮换 API Key', '旧 Key 会立即失效，确认轮换？');
        if (!ok) {
            openAppEditor(app);
            return;
        }
        try {
            const result = await api(`/api/apps/${app.id}/rotate-key`, { method: 'POST' });
            $('#modalTitle').textContent = '新的 API Key';
            $('#modalBody').innerHTML = `
                <p class="confirm-text">请立即保存，关闭后无法再次完整查看。</p>
                <input class="key-display" readonly value="${escapeHtml(result.apiKey)}">
                <div class="form-actions">
                    <button class="btn primary small" type="button" data-close>我已保存</button>
                </div>`;
            showModal();
            $('#modalBody [data-close]').addEventListener('click', () => {
                closeModal();
                loadApps();
            });
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function toggleAppStatus(app) {
        try {
            await api(`/api/apps/${app.id}/status`, {
                method: 'PUT',
                body: { enabled: !app.status }
            });
            toast(app.status ? '应用已停用，API Key 同时失效' : '应用已启用', 'gold');
            loadApps();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function deleteApp(app) {
        const ok = await confirmDialog('删除应用', `删除「${app.name}」后该应用的配置将不可用，确认继续？`);
        if (!ok) { return; }
        try {
            await api(`/api/apps/${app.id}`, { method: 'DELETE' });
            toast('应用已删除');
            loadApps();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    /**
     * 解析 key=value 形式的变量表，返回变量与逐行错误，供提交前校验。
     */
    function parseVariables(text) {
        const variables = Object.create(null);
        const errors = [];
        String(text || '').split('\n').forEach((line, index) => {
            const lineNo = index + 1;
            const trimmed = line.trim();
            if (!trimmed) { return; }
            const separator = trimmed.indexOf('=');
            if (separator <= 0) {
                errors.push(`第 ${lineNo} 行缺少 key=value 格式：${trimmed}`);
                return;
            }
            const key = trimmed.slice(0, separator).trim();
            const value = trimmed.slice(separator + 1).trim();
            if (!PROMPT_VARIABLE_PATTERN.test(key)) {
                errors.push(`第 ${lineNo} 行变量名不合法：${key}（仅允许字母、数字、下划线，不能以数字开头）`);
                return;
            }
            if (PROMPT_BUILTIN_VARIABLES.has(key)) {
                errors.push(`第 ${lineNo} 行变量名与内置变量冲突：${key}`);
                return;
            }
            if (value.length > PROMPT_VARIABLE_VALUE_MAX) {
                errors.push(`第 ${lineNo} 行变量值超过 ${PROMPT_VARIABLE_VALUE_MAX} 字`);
                return;
            }
            if (Object.prototype.hasOwnProperty.call(variables, key)) {
                errors.push(`第 ${lineNo} 行变量重复定义：${key}`);
                return;
            }
            if (Object.keys(variables).length >= PROMPT_VARIABLE_COUNT_MAX) {
                errors.push(`变量个数不能超过 ${PROMPT_VARIABLE_COUNT_MAX} 个`);
                return;
            }
            variables[key] = value;
        });
        return { variables, errors };
    }

    /**
     * 扫描 Prompt 中引用但未定义的变量，内置变量与已配置变量都视为已定义。
     */
    function undefinedPromptVariables(template, variables) {
        const missing = [];
        const matcher = new RegExp(PROMPT_VARIABLE_REF_SOURCE, 'g');
        let match;
        while ((match = matcher.exec(String(template || '')))) {
            const key = match[1];
            if (PROMPT_BUILTIN_VARIABLES.has(key)) { continue; }
            if (Object.prototype.hasOwnProperty.call(variables, key)) { continue; }
            if (!missing.includes(key)) { missing.push(key); }
        }
        return missing;
    }

    function formatVariables(variables) {
        return Object.entries(variables || {})
            .map(([key, value]) => key + '=' + value)
            .join('\n');
    }

    async function openAppVersions(app) {
        $('#modalTitle').textContent = `${app.name} · 版本历史`;
        $('#modalBody').innerHTML = '<div class="empty-hint">加载中…</div>';
        let versions = [];
        try {
            versions = await api(`/api/apps/${app.id}/versions`);
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        if (!versions.length) {
            $('#modalBody').innerHTML = '<div class="empty-hint">还没有版本记录。</div>';
            return;
        }
        showModal();
        $('#modalBody').innerHTML = versions.map(item => `
            <div class="version-item">
                <div class="version-head">
                    <b>v${item.version}</b>
                    <span>${escapeHtml(item.createdBy || '—')} · ${formatTime(item.createTime)}</span>
                </div>
                <div class="version-vars">${Object.entries(item.promptVariables || {})
                    .map(([key, value]) => `${escapeHtml(key)}=${escapeHtml(value)}`).join(' · ') || '无变量'}</div>
                <div class="version-prompt">${escapeHtml(item.systemPrompt || '使用系统默认 prompt')}</div>
                <div class="version-actions">
                    <button class="mini-btn" data-restore="${item.version}">恢复此版本</button>
                </div>
            </div>`).join('');
        $$('#modalBody [data-restore]').forEach(button => {
            button.addEventListener('click', async () => {
                const version = button.dataset.restore;
                const ok = await confirmDialog('恢复版本',
                    `将 prompt 与变量恢复到 v${version}，并生成一个新版本，确认继续？`);
                if (!ok) {
                    openAppVersions(app);
                    return;
                }
                try {
                    await api(`/api/apps/${app.id}/versions/${version}/restore`, { method: 'POST' });
                    toast('已恢复并生成新版本', 'gold');
                    closeModal();
                    loadApps();
                } catch (error) {
                    toast(error.message, 'error');
                }
            });
        });
    }

    /* ---------------- 命中测试 ---------------- */
    function bindHitTest() {
        $('#hitForm').addEventListener('submit', runHitTest);
    }

    async function loadHitOptions() {
        if (!state.kbs.length) { await loadKbs(); }
        if (!state.apps.length) { await loadApps(false); }
        const appSelect = $('#hitApp');
        const kbSelect = $('#hitKb');
        if (!appSelect || !kbSelect) { return; }
        const currentApp = appSelect.value;
        const currentKb = kbSelect.value;
        appSelect.innerHTML = '<option value="">默认配置</option>' + state.apps
            .map(app => `<option value="${app.id}">${escapeHtml(app.name)}</option>`).join('');
        kbSelect.innerHTML = '<option value="">全部知识库</option>' + state.kbs
            .map(kb => `<option value="${kb.id}">${escapeHtml(kb.name)}</option>`).join('');
        appSelect.value = currentApp;
        kbSelect.value = currentKb;
    }

    async function runHitTest(event) {
        event.preventDefault();
        const question = $('#hitQuestion').value.trim();
        if (!question) {
            toast('请输入测试问题', 'error');
            return;
        }
        const button = $('#hitForm button[type="submit"]');
        const results = $('#hitResults');
        const summary = $('#hitSummary');
        button.disabled = true;
        button.textContent = '检索中…';
        results.innerHTML = '';
        summary.textContent = '';
        const payload = {
            question,
            topK: Number($('#hitTopK').value) || 5,
            appId: $('#hitApp').value ? Number($('#hitApp').value) : null,
            kbId: $('#hitKb').value ? Number($('#hitKb').value) : null
        };
        try {
            const hits = await api('/api/hit-test', { method: 'POST', body: payload });
            if (!hits.length) {
                summary.textContent = '没有命中任何切片，可尝试换问法或检查切片是否停用。';
                return;
            }
            summary.textContent = `命中 ${hits.length} 条 · TopK ${payload.topK} · ${payload.appId ? '应用配置' : '默认配置'}`;
            results.innerHTML = hits.map((hit, index) => `
                <div class="hit-card">
                    <div class="hit-head">
                        <b>#${index + 1} ${escapeHtml(hit.fileName || '未知文档')} · ${escapeHtml(hit.sectionTitle || '正文')}</b>
                        <span>切片 ${hit.chunkIndex + 1}</span>
                    </div>
                    <div class="hit-scores">
                        <span class="score-pill total">总分 ${hit.score.toFixed(4)}</span>
                        <span class="score-pill">语义 ${hit.semanticScore.toFixed(4)}</span>
                        <span class="score-pill">词面 ${hit.lexicalScore.toFixed(4)}</span>
                        <div class="score-bar"><i style="width:${Math.max(0, Math.min(1, hit.score)) * 100}%"></i></div>
                    </div>
                    <div class="hit-text">${escapeHtml((hit.content || '').slice(0, 240))}</div>
                </div>`).join('');
        } catch (error) {
            summary.textContent = '';
            toast(error.message, 'error');
        } finally {
            button.disabled = false;
            button.textContent = '开始测试';
        }
    }

    async function reparseDoc(doc) {
        const ok = await confirmDialog('重新解析文档', `将清空「${doc.fileName}」的现有切片并重新入库，确认继续？`);
        if (!ok) { return; }
        try {
            await api(`/api/doc/${doc.id}/reparse`, { method: 'POST' });
            toast('已提交重新解析', 'gold');
            loadDocs();
            schedulePoll();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function deleteDoc(doc) {
        const ok = await confirmDialog('删除文档', `删除「${doc.fileName}」会级联清理切片与向量索引，确认继续？`);
        if (!ok) { return; }
        try {
            await api(`/api/doc/${doc.id}`, { method: 'DELETE' });
            toast('文档已删除');
            loadDocs();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    /* ---------------- 对话（知识 + 业务统一入口） ---------------- */
    function bindChat() {
        const form = $('#chatForm');
        const input = $('#chatInput');
        if (!form) { return; }

        form.addEventListener('submit', event => {
            event.preventDefault();
            sendMessage();
        });
        input.addEventListener('keydown', event => {
            if (event.key === 'Enter' && !event.shiftKey) {
                event.preventDefault();
                sendMessage();
            }
        });
        input.addEventListener('input', () => autoGrow(input));
        bindChatPrompts();
        $$('#chatModes button').forEach(button => {
            button.addEventListener('click', () => setChatMode(button.dataset.mode));
        });
        const reset = $('#chatNewSession');
        if (reset) { reset.addEventListener('click', resetChat); }
        const history = $('#chatHistory');
        if (history) { history.addEventListener('click', openChatHistory); }
        bindChatAttach();
    }

    /* 附件：复用知识库入库接口。上传后必须等解析完成（READY）才提问，否则检索不到内容。 */
    function bindChatAttach() {
        const button = $('#chatAttach');
        const picker = $('#chatFile');
        if (!button || !picker) { return; }
        button.addEventListener('click', () => picker.click());
        picker.addEventListener('change', () => {
            const file = picker.files && picker.files[0];
            picker.value = '';
            uploadChatFile(file);
        });
        setAttachStatus('');
    }

    function setAttachStatus(text, kind) {
        const host = $('#chatAttachStatus');
        if (!host) { return; }
        host.textContent = text || '';
        host.className = 'attach-status' + (text ? '' : ' hidden') + (kind ? ' ' + kind : '');
    }

    async function uploadChatFile(file) {
        if (!file) { return; }
        if (!UPLOAD_ALLOWED.test(file.name)) {
            toast('不支持的文件类型：' + file.name, 'error');
            return;
        }
        if (file.size > UPLOAD_MAX_SIZE) {
            toast('文件超过 20MB，请拆分后再试', 'error');
            return;
        }
        const button = $('#chatAttach');
        if (button) { button.disabled = true; }
        setAttachStatus(`《${file.name}》上传中…`);
        try {
            const kbId = await ensureChatKb();
            const form = new FormData();
            form.append('file', file);
            if (kbId) { form.append('kbId', String(kbId)); }
            const doc = await api('/api/doc/upload', { method: 'POST', body: form });
            const docId = doc && doc.id;
            state.chatParsing = { name: file.name, kbId, docId, ready: false };
            setAttachStatus(`《${file.name}》解析中，完成后才能检索…`);
            const status = await waitChatDocReady(kbId, docId, file.name);
            if (status === 'READY') {
                state.chatParsing = null;
                setAttachStatus(`《${file.name}》已入库，可直接提问`, 'ok');
                const input = $('#chatInput');
                if (input) {
                    input.value = `请基于《${file.name}》回答：`;
                    autoGrow(input);
                    input.focus();
                }
                toast('解析完成，已入库：' + file.name, 'ok');
            } else if (status === 'FAILED') {
                state.chatParsing = null;
                setAttachStatus(`《${file.name}》解析失败，请检查文件后重传`, 'error');
                toast('解析失败：' + file.name, 'error');
            } else {
                state.chatParsing = null;
                setAttachStatus(`《${file.name}》仍在解析，稍后可在知识库查看进度`, 'error');
                toast('解析超时，请到知识库页确认解析状态后再提问', 'error');
            }
        } catch (error) {
            state.chatParsing = null;
            setAttachStatus('', '');
            toast('上传失败：' + error.message, 'error');
        } finally {
            if (button) { button.disabled = false; }
        }
    }

    /** 轮询文档状态直到 READY / FAILED，最长 90 秒。 */
    async function waitChatDocReady(kbId, docId, fileName) {
        const query = kbId ? `?kbId=${encodeURIComponent(kbId)}` : '';
        for (let i = 0; i < 45; i++) {
            if (i > 0) { await new Promise(resolve => setTimeout(resolve, 2000)); }
            let docs = [];
            try {
                docs = await api('/api/doc/list' + query) || [];
            } catch (ignored) {
                continue;
            }
            const hit = docs.find(doc => (docId && doc.id === docId) || doc.fileName === fileName);
            if (!hit) { continue; }
            if (hit.status === 'READY') { return 'READY'; }
            if (hit.status === 'FAILED') { return 'FAILED'; }
            const chunkHint = hit.chunkCount ? `（已切 ${hit.chunkCount} 块）` : '';
            setAttachStatus(`《${fileName}》解析中…${chunkHint}`);
        }
        return 'TIMEOUT';
    }

    /** 聊天侧上传需要一个归属知识库：优先当前选中，其次第一个可用知识库。 */
    async function ensureChatKb() {
        if (state.currentKbId) { return state.currentKbId; }
        if (!state.kbs || !state.kbs.length) {
            state.kbs = await api('/api/kb') || [];
        }
        const first = (state.kbs || [])[0];
        if (!first) {
            throw new Error('还没有知识库，请先在「知识库」页新建');
        }
        return first.id;
    }

    let chatPromptBound = false;
    /** 用事件委托，空状态重绘后示例按钮仍然只触发一次。 */
    function bindChatPrompts() {
        if (chatPromptBound) { return; }
        chatPromptBound = true;
        document.addEventListener('click', event => {
            const button = event.target.closest('#chatPromptsKb button, #chatPromptsAgent button');
            if (!button) { return; }
            const input = $('#chatInput');
            if (!input) { return; }
            input.value = button.dataset.prompt || '';
            autoGrow(input);
            sendMessage();
        });
    }

    const CHAT_EMPTY_KB_HTML = `
        <div class="empty-state">
            <div class="empty-mark gold">⌘</div>
            <h4>知识库问答</h4>
            <p>只依据已入库的资料回答，答案带来源标注；资料里没有的会直接说没找到。</p>
            <div class="prompt-groups" id="chatPromptsKb">
                <div class="prompt-group">
                    <span class="prompt-group-label">制度与流程</span>
                    <div class="prompt-grid">
                        <button data-prompt="单笔退款超过 500 元要走什么审批？">审批阈值</button>
                        <button data-prompt="退款多久能到账？">退款时效</button>
                        <button data-prompt="一线城市出差住宿每晚最多报销多少？">差旅住宿标准</button>
                    </div>
                </div>
                <div class="prompt-group">
                    <span class="prompt-group-label">合规与运营</span>
                    <div class="prompt-grid">
                        <button data-prompt="客户手机号可以直接发给快递公司吗？">数据合规</button>
                        <button data-prompt="双十二大促期间退货按什么口径处理？">大促售后口径</button>
                    </div>
                </div>
            </div>
        </div>`;

    const CHAT_EMPTY_AGENT_HTML = `
        <div class="empty-state">
            <div class="empty-mark gold">⌘</div>
            <h4>业务办理</h4>
            <p>直接查单据、库存、客户与审批，写操作会先给预览，确认后才执行。</p>
            <div class="prompt-groups" id="chatPromptsAgent">
                <div class="prompt-group">
                    <span class="prompt-group-label">查询</span>
                    <div class="prompt-grid">
                        <button data-prompt="查一下订单 SO20261201001 的状态">查单据</button>
                        <button data-prompt="哪些商品缺货，需要补货？">库存预警</button>
                        <button data-prompt="现在有哪些待审批的售后？">审批池</button>
                        <button data-prompt="现在有哪些待办？">今日待办</button>
                    </div>
                </div>
                <div class="prompt-group">
                    <span class="prompt-group-label">办理</span>
                    <div class="prompt-grid">
                        <button data-prompt="帮我评估 SO20261204006 能不能退货">退货评估</button>
                        <button data-prompt="查一下客户李娜的档案">客户档案</button>
                    </div>
                </div>
            </div>
        </div>`;

    function emptyStateHtml(mode) {
        return mode === 'agent' ? CHAT_EMPTY_AGENT_HTML : CHAT_EMPTY_KB_HTML;
    }

    const CHAT_SESSION_PREFIX = 'kb-chat-session:';
    const CHAT_MODE_LABEL = { kb: '知识库', agent: '业务办理' };

    /** 会话 id 前缀标识所属窗口；老会话没有前缀，归知识库。 */
    function sessionMode(id) {
        return id && String(id).startsWith('agent-') ? 'agent' : 'kb';
    }

    /** 两个模式各存一份会话 id：知识库与业务办理不共用上下文。 */
    function loadChatSession(user, mode) {
        const name = user || 'anonymous';
        try {
            const saved = localStorage.getItem(CHAT_SESSION_PREFIX + name + ':' + mode);
            if (saved) { return saved; }
            // 兼容旧版单会话：老 id 归到知识库窗口，避免升级后知识库历史看起来丢了
            if (mode === 'kb') {
                const legacy = localStorage.getItem(CHAT_SESSION_PREFIX + name);
                if (legacy) { return legacy; }
            }
        } catch (ignored) { /* 隐私模式禁用 localStorage 时退回内存会话 */ }
        return sessionId(mode);
    }

    function persistChatSession() {
        try {
            const name = state.user || 'anonymous';
            Object.keys(CHAT_MODE_LABEL).forEach(mode => {
                const id = state.chatSessions[mode];
                if (id) { localStorage.setItem(CHAT_SESSION_PREFIX + name + ':' + mode, id); }
            });
        } catch (ignored) { /* 存不了就只在本次页面内有效 */ }
    }

    function chatHost(mode) {
        return $((mode || state.chatMode) === 'agent' ? '#chatMessagesAgent' : '#chatMessagesKb');
    }

    function sessionLabel() {
        const label = $('#chatSession');
        if (label) { label.textContent = 'SESSION ' + shortId(state.chatSession); }
    }

    function resetChat() {
        const mode = state.chatMode;
        const previous = state.chatSession;
        state.chatSessions[mode] = sessionId(mode);
        state.chatSession = state.chatSessions[mode];
        persistChatSession();
        sessionLabel();
        const host = chatHost(mode);
        if (host) {
            host.innerHTML = emptyStateHtml(mode);
            bindChatPrompts();
        }
        toast(`已开启新的${CHAT_MODE_LABEL[mode]}会话，历史上下文不再引用`, 'ok');
        // 前端换 id 只断开引用，服务端旧键要显式清掉，否则记忆会占到 TTL 到期
        if (previous) {
            api('/api/chat/unified/session/reset', {
                method: 'POST',
                body: { sessionId: previous }
            }).catch(() => { /* 清理失败不影响新会话，旧键会按 7 天 TTL 自然过期 */ });
        }
    }

    /** 清空全部会话后两个窗口都要回到各自的初始态。 */
    function resetAllChats() {
        Object.keys(CHAT_MODE_LABEL).forEach(mode => {
            const previous = state.chatSessions[mode];
            state.chatSessions[mode] = sessionId(mode);
            if (previous) {
                api('/api/chat/unified/session/reset', { method: 'POST', body: { sessionId: previous } })
                    .catch(() => { /* 同上，失败交给 TTL */ });
            }
            const host = chatHost(mode);
            if (host) { host.innerHTML = emptyStateHtml(mode); }
        });
        state.chatSession = state.chatSessions[state.chatMode];
        persistChatSession();
        sessionLabel();
        bindChatPrompts();
    }

    /* ---------------- 会话历史（MySQL 持久化，可回看/续聊） ---------------- */
    async function openChatHistory() {
        showModal();
        $('#modalTitle').textContent = '会话历史';
        $('#modalBody').innerHTML = '<div class="empty-hint">加载中…</div>';
        await renderChatHistoryList('');
    }

    /* 命中片段高亮：先整体转义，再把关键词包成 <mark>，避免片段里的标签被执行 */
    function highlightSnippet(text, keyword) {
        const safe = escapeHtml(text || '');
        const key = (keyword || '').trim();
        if (!key) { return safe; }
        const pattern = escapeHtml(key).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        try {
            return safe.replace(new RegExp(pattern, 'gi'), match => `<mark>${match}</mark>`);
        } catch (error) {
            return safe;
        }
    }

    async function renderChatHistoryList(keyword) {
        let sessions = [];
        let hits = [];
        const query = (keyword || '').trim();
        try {
            const requests = [api('/api/chat/sessions' + (query ? '?keyword=' + encodeURIComponent(query) : ''))];
            if (query) {
                requests.push(api('/api/chat/search?q=' + encodeURIComponent(query) + '&limit=30'));
            }
            const results = await Promise.all(requests);
            sessions = results[0] || [];
            hits = query ? (results[1] || []) : [];
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        const current = state.chatSession;
        const rows = sessions.length ? sessions.map(item => `
            <div class="history-row${item.sessionId === current ? ' current' : ''}">
                <div class="history-main">
                    <b>${escapeHtml(item.title || '未命名会话')}<span class="history-tag">${CHAT_MODE_LABEL[sessionMode(item.sessionId)]}</span>${item.sessionId === current ? '<span class="history-tag">当前</span>' : ''}</b>
                    <small>${formatTime(item.updateTime)} · ${formatNumber(item.messageCount)} 条消息</small>
                    <p>${escapeHtml(item.lastMessage || '')}</p>
                </div>
                <div class="history-actions">
                    <button class="mini-btn" data-action="open" data-session="${escapeHtml(item.sessionId)}">打开</button>
                    <button class="mini-btn" data-action="rename" data-session="${escapeHtml(item.sessionId)}" data-title="${escapeHtml(item.title || '')}">重命名</button>
                    <button class="mini-btn danger" data-action="delete" data-session="${escapeHtml(item.sessionId)}">删除</button>
                </div>
            </div>`).join('') : `<div class="empty-hint">${query ? '没有标题匹配的会话，可看下方消息命中。' : '还没有会话记录，先在问答里问一句。'}</div>`;
        const hitRows = hits.length ? hits.map(item => `
            <div class="history-row hit">
                <div class="history-main">
                    <b>${escapeHtml(item.sessionTitle || '未命名会话')}<span class="history-tag">${item.role === 'user' ? '我' : 'AI'}</span></b>
                    <small>${formatTime(item.createTime)}${item.intent ? ' · ' + escapeHtml(item.intent) : ''}</small>
                    <p>${highlightSnippet(item.snippet, query)}</p>
                </div>
                <div class="history-actions">
                    <button class="mini-btn" data-action="open" data-session="${escapeHtml(item.sessionId)}">打开</button>
                </div>
            </div>`).join('') : '<div class="empty-hint">没有匹配的消息内容。</div>';
        $('#modalBody').innerHTML = `
            <div class="history-toolbar">
                <span class="history-count">${formatNumber(sessions.length)} 个会话${query ? ` · ${formatNumber(hits.length)} 条消息命中` : ''}</span>
                <button class="mini-btn danger" data-action="clear-all">清空全部</button>
            </div>
            <form class="history-search" id="historySearch">
                <input id="historyKeyword" placeholder="搜索标题或消息内容…" value="${escapeHtml(query)}">
                <button class="btn ghost small" type="submit">搜索</button>
            </form>
            <div class="history-list">${rows}</div>
            ${query ? `<div class="history-section-title">消息命中</div>
                <div class="history-list history-hits">${hitRows}</div>` : ''}`;
        $('#historySearch').addEventListener('submit', event => {
            event.preventDefault();
            renderChatHistoryList($('#historyKeyword').value.trim());
        });
        $$('#modalBody [data-action]').forEach(button => {
            button.addEventListener('click', async () => {
                const action = button.dataset.action;
                const targetSession = button.dataset.session;
                if (action === 'open') { openChatSession(targetSession); return; }
                if (action === 'clear-all') {
                    const confirmed = await confirmDialog('清空全部会话',
                        '将删除你的全部会话记录与消息，删除后无法恢复，确定继续？');
                    if (!confirmed) { return; }
                    try {
                        const result = await api('/api/chat/sessions', { method: 'DELETE' });
                        resetAllChats();
                        toast(`已清空 ${formatNumber((result && result.sessions) || 0)} 个会话`, 'ok');
                        renderChatHistoryList('');
                    } catch (error) {
                        toast(error.message, 'error');
                    }
                    return;
                }
                if (action === 'rename') {
                    const title = window.prompt('会话标题', button.dataset.title || '');
                    if (!title || !title.trim()) { return; }
                    try {
                        await api('/api/chat/sessions/' + encodeURIComponent(targetSession), {
                            method: 'PUT',
                            body: { title: title.trim() }
                        });
                        toast('标题已更新');
                        renderChatHistoryList($('#historyKeyword').value.trim());
                    } catch (error) {
                        toast(error.message, 'error');
                    }
                    return;
                }
                if (action === 'delete') {
                    const confirmed = await confirmDialog('删除会话', '删除后会话记录与消息都会移除，确定删除？');
                    if (!confirmed) { return; }
                    try {
                        await api('/api/chat/sessions/' + encodeURIComponent(targetSession), { method: 'DELETE' });
                        const deletedMode = sessionMode(targetSession);
                        if (state.chatSessions[deletedMode] === targetSession) {
                            if (state.chatMode === deletedMode) {
                                resetChat();
                            } else {
                                state.chatSessions[deletedMode] = sessionId(deletedMode);
                                persistChatSession();
                            }
                        }
                        toast('会话已删除');
                        renderChatHistoryList($('#historyKeyword').value.trim());
                    } catch (error) {
                        toast(error.message, 'error');
                    }
                }
            });
        });
    }

    async function openChatSession(sessionId) {
        let messages = [];
        try {
            messages = await api('/api/chat/sessions/' + encodeURIComponent(sessionId) + '/messages') || [];
        } catch (error) {
            toast(error.message, 'error');
            return;
        }
        closeModal();
        navigate('chat');
        setChatMode(sessionMode(sessionId));
        state.chatSessions[state.chatMode] = sessionId;
        state.chatSession = sessionId;
        persistChatSession();
        sessionLabel();
        const host = chatHost();
        host.innerHTML = '';
        if (!messages.length) {
            host.innerHTML = emptyStateHtml(state.chatMode);
            bindChatPrompts();
            host.append(emptyHintNode('这条会话没有可回放的消息。'));
            return;
        }
        messages.forEach(message => renderHistoryMessage(host, message));
        if (state.chatMode === 'agent') {
            // 历史消息只存正文，没有随消息落库的 options：给最后一条回答挂一组通用下一步
            const assistants = host.querySelectorAll('.msg.assistant');
            const last = assistants[assistants.length - 1];
            const body = last && last.querySelector('.msg-body');
            const meta = body && body.querySelector('.msg-meta');
            if (body && meta) { renderOptions({ body, meta }, [], 'agent'); }
        }
        host.scrollTop = host.scrollHeight;
        // 把历史回填给 AI 侧记忆，保证「打开旧会话继续问」时模型还接得上
        api('/api/chat/sessions/' + encodeURIComponent(sessionId) + '/resume', { method: 'POST' })
            .then(result => {
                const turns = result && result.seededTurns ? result.seededTurns : 0;
                toast(turns ? `已加载历史会话（回填 ${turns} 轮上下文），可直接继续追问`
                            : '已加载历史会话，可直接继续追问', 'ok');
            })
            .catch(() => toast('已加载历史会话；上下文回填失败，模型可能只看到本轮问题', 'warn'));
    }

    function renderHistoryMessage(host, message) {
        if (message.role === 'user') {
            appendUserMessage(host, message.content || '');
            return;
        }
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant';
        wrapper.innerHTML = '<div class="avatar">AI</div>';
        const body = document.createElement('div');
        body.className = 'msg-body';
        if (message.intent) {
            const chip = document.createElement('div');
            chip.className = 'route-chip';
            chip.textContent = message.intent;
            body.append(chip);
        }
        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        bubble.innerHTML = renderMarkdown(message.content || '');
        body.append(bubble);
        const meta = document.createElement('div');
        meta.className = 'msg-meta';
        const parts = [formatTime(message.createTime)];
        if (message.toolNames) { parts.push('TOOL ' + message.toolNames); }
        meta.textContent = parts.join(' · ');
        body.append(meta);
        wrapper.append(body);
        host.append(wrapper);
    }

    function emptyHintNode(text) {
        const node = document.createElement('div');
        node.className = 'empty-hint';
        node.textContent = text;
        return node;
    }

    const CHAT_MODE_HINT = {
        kb: '知识库：只依据私有资料回答，并标注来源',
        agent: '业务办理：调用单据、规则与审批工具后汇总'
    };

    /** 只允许知识库 / 业务办理两种模式，切换时各用各的会话与消息面板。 */
    function setChatMode(mode) {
        const next = mode === 'agent' ? 'agent' : 'kb';
        if (state.chatting.chat && next !== state.chatMode) {
            toast('正在回答，请等当前回答结束后再切换模式', 'error');
            return;
        }
        state.chatSessions[state.chatMode] = state.chatSession;
        state.chatMode = next;
        state.chatSession = state.chatSessions[next] || sessionId(next);
        state.chatSessions[next] = state.chatSession;
        persistChatSession();
        $$('#chatModes button').forEach(button => {
            button.classList.toggle('active', button.dataset.mode === next);
        });
        const kbHost = $('#chatMessagesKb');
        const agentHost = $('#chatMessagesAgent');
        if (kbHost) { kbHost.classList.toggle('hidden', next !== 'kb'); }
        if (agentHost) { agentHost.classList.toggle('hidden', next !== 'agent'); }
        const hint = $('#intentHint');
        if (hint) { hint.textContent = CHAT_MODE_HINT[next]; }
        // 业务办理默认不展示上传入口：文档只在业务真需要（知识缺失/用户主动要补资料）时出现
        const attach = $('#chatAttach');
        if (attach) { attach.classList.toggle('hidden', next === 'agent'); }
        const composer = $('#chatForm');
        if (composer) { composer.classList.toggle('no-attach', next === 'agent'); }
        if (next === 'agent') { setAttachStatus(''); }
        sessionLabel();
        const input = $('#chatInput');
        if (input) {
            input.placeholder = next === 'agent'
                ? '例如：查一下订单 SO20261201001 的状态 / 现在有哪些待办'
                : '例如：7 天无理由退货怎么规定的 / 一线城市住宿标准';
        }
        const host = chatHost(next);
        if (host) { host.scrollTop = host.scrollHeight; }
    }

    async function sendMessage() {
        if (state.chatting.chat) { return; }
        const input = $('#chatInput');
        const question = input.value.trim();
        if (!question) { return; }
        if (state.chatParsing && !state.chatParsing.ready
            && /文档|附件|资料|上传|这份|该份/.test(question)) {
            toast(`《${state.chatParsing.name}》还在解析，等入库后再问才能检索到内容`, 'error');
            return;
        }

        state.chatting.chat = true;
        const sendBtn = $('#chatForm .send-btn');
        sendBtn.disabled = true;
        input.value = '';
        autoGrow(input);

        const host = chatHost();
        const mode = state.chatMode;
        clearEmptyState(host);
        appendUserMessage(host, question);
        const typing = appendTyping(host);

        const appSelect = $('#chatApp');
        const appId = appSelect && appSelect.value ? Number(appSelect.value) : null;
        const outgoing = state.commerce.agentOrder && !question.includes(state.commerce.agentOrder)
            ? `[单据 ${state.commerce.agentOrder}] ${question}`
            : question;
        const payload = {
            sessionId: state.chatSession,
            message: outgoing,
            appId,
            mode: mode
        };

        let shell = null;
        let serverError = null;
        try {
            await consumeSse('/api/chat/unified/ask/stream', payload, (event, data) => {
                if (event === 'route') {
                    typing.remove();
                    if (!shell) { shell = createAssistantShell(host, {}); }
                    applyRoute(shell, data);
                } else if (event === 'meta') {
                    typing.remove();
                    if (!shell) { shell = createAssistantShell(host, data); }
                    mergeMetaBlocks(shell, data);
                    updateAssistantMeta(shell, data);
                } else if (event === 'delta') {
                    if (!shell) {
                        typing.remove();
                        shell = createAssistantShell(host, {});
                    }
                    shell.raw = (shell.raw || '') + (data.text || '');
                    shell.bubble.innerHTML = renderMarkdown(shell.raw);
                    host.scrollTop = host.scrollHeight;
                } else if (event === 'done') {
                    if (!shell) {
                        typing.remove();
                        shell = createAssistantShell(host, {});
                    }
                    mergeMetaBlocks(shell, data);
                    updateAssistantMeta(shell, data);
                    renderOptions(shell, data.options, mode, needsDocUpload(data, mode, shell.raw));
                } else if (event === 'error') {
                    serverError = data.message || '请求失败';
                }
            });
        } catch (streamFailure) {
            // 浏览器不支持流式或网络中断时，回退到普通接口
            try {
                const data = await api('/api/chat/unified/ask', { method: 'POST', body: payload });
                if (shell) { shell.wrapper.remove(); }
                appendAssistantMessage(host, data);
                serverError = null;
            } catch (fallbackFailure) {
                serverError = serverError || fallbackFailure.message;
            }
        } finally {
            typing.remove();
            if (serverError) {
                if (shell) {
                    updateAssistantMeta(shell, { degraded: true, error: serverError });
                } else {
                    appendErrorMessage(host, serverError);
                }
            }
            state.chatting.chat = false;
            sendBtn.disabled = false;
            input.focus();
            host.scrollTop = host.scrollHeight;
        }
    }

    function mergeMetaBlocks(shell, data) {
        if (!shell.toolsRendered && Array.isArray(data.toolCalls) && data.toolCalls.length) {
            shell.body.insertBefore(renderToolStrip(data.toolCalls), shell.bubble);
            shell.toolsRendered = true;
        }
        if (!shell.sourcesRendered && Array.isArray(data.sources) && data.sources.length) {
            shell.body.insertBefore(renderSources(data.sources), shell.meta);
            shell.sourcesRendered = true;
        }
    }

    function applyRoute(shell, route) {
        const engine = String(route.engine || 'RAG').toUpperCase();
        const variant = engine === 'AGENT' ? 'agent' : (engine === 'CHAT' ? 'chat' : 'kb');
        shell.route.className = 'route-chip ' + variant;
        const fallbackLabel = engine === 'AGENT' ? '业务办理' : (engine === 'CHAT' ? '闲聊' : '知识库');
        shell.route.innerHTML = `<span class="route-dot"></span>
            <b>${escapeHtml(route.intentLabel || fallbackLabel)}</b>
            <span class="route-reason">${escapeHtml(route.reason || '')}</span>
            <span class="route-engine">${escapeHtml(engine)}</span>`;
    }

    async function consumeSse(url, payload, onEvent) {
        const headers = { 'Content-Type': 'application/json; charset=utf-8' };
        if (state.token) {
            headers['Authorization'] = 'Bearer ' + state.token;
        }
        const response = await fetch(url, {
            method: 'POST',
            headers,
            body: JSON.stringify(payload)
        });
        if (response.status === 401) {
            clearToken();
            showLogin();
            throw new Error('登录已过期，请重新登录');
        }
        if (!response.ok) {
            let message = `HTTP ${response.status}`;
            try {
                const text = await response.text();
                if (text) { message = JSON.parse(text).message || message; }
            } catch (ignored) { /* 保持默认提示 */ }
            throw new Error(message);
        }
        if (!response.body) {
            throw new Error('当前浏览器不支持流式响应');
        }
        const reader = response.body.getReader();
        const decoder = new TextDecoder('utf-8');
        let buffer = '';
        while (true) {
            const chunk = await reader.read();
            if (chunk.done) { break; }
            buffer += decoder.decode(chunk.value, { stream: true });
            let boundary = buffer.indexOf('\n\n');
            while (boundary >= 0) {
                const frame = buffer.slice(0, boundary);
                buffer = buffer.slice(boundary + 2);
                handleSseFrame(frame, onEvent);
                boundary = buffer.indexOf('\n\n');
            }
        }
        if (buffer.trim()) { handleSseFrame(buffer, onEvent); }
    }

    function handleSseFrame(frame, onEvent) {
        let event = 'message';
        let data = '';
        frame.split('\n').forEach(line => {
            if (line.startsWith('event:')) {
                event = line.slice(6).trim();
            } else if (line.startsWith('data:')) {
                data += line.slice(5).trim();
            }
        });
        if (!data) { return; }
        let parsed;
        try {
            parsed = JSON.parse(data);
        } catch (ignored) {
            return;
        }
        onEvent(event, parsed);
    }

    function createAssistantShell(host, data) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant' + (data.degraded ? ' error' : '');
        wrapper.innerHTML = '<div class="avatar">AI</div>';

        const body = document.createElement('div');
        body.className = 'msg-body';

        const route = document.createElement('div');
        route.className = 'route-chip hidden';
        body.append(route);

        let toolsRendered = false;
        if (Array.isArray(data.toolCalls) && data.toolCalls.length) {
            body.append(renderToolStrip(data.toolCalls));
            toolsRendered = true;
        }

        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        body.append(bubble);

        let sourcesRendered = false;
        if (Array.isArray(data.sources) && data.sources.length) {
            body.append(renderSources(data.sources));
            sourcesRendered = true;
        }

        const meta = document.createElement('div');
        meta.className = 'msg-meta';
        body.append(meta);

        wrapper.append(body);
        host.append(wrapper);
        host.scrollTop = host.scrollHeight;
        if (data.intentLabel || data.engine) {
            applyRoute({ route }, data);
        }
        return { wrapper, bubble, meta, body, route, toolsRendered, sourcesRendered, raw: '' };
    }

    function renderToolStrip(calls) {
        const strip = document.createElement('div');
        strip.className = 'tool-strip';
        calls.forEach((call, index) => {
            const chip = document.createElement('span');
            chip.className = 'tool-chip' + (call.success ? '' : ' fail')
                + (call.sideEffect ? ' side-effect' : '');
            chip.title = `${call.toolName}${call.args ? ' · ' + call.args : ''}`;
            chip.innerHTML = `<span class="tick">${call.success ? '✓' : '!'}</span>
                <span class="step">${index + 1}</span>
                <span>${escapeHtml(call.label || call.toolName)}</span>
                <span class="tool-name">${escapeHtml(call.toolName)}</span>
                <span style="color:var(--faint)">${call.elapsedMs}ms</span>`;
            strip.append(chip);
        });
        return strip;
    }

    /** 来源片段来自切片原文，可能带 Markdown 表格的 HTML，先转成纯文本再展示。 */
    function plainSnippet(text, limit) {
        const raw = String(text || '')
            .replace(/<[^>]*>/g, ' ')
            .replace(/&nbsp;/gi, ' ')
            .replace(/&lt;/gi, '<')
            .replace(/&gt;/gi, '>')
            .replace(/&amp;/gi, '&')
            .replace(/\s+/g, ' ')
            .trim();
        return raw.length > limit ? raw.slice(0, limit) + '…' : raw;
    }

    function renderSources(list) {
        const sources = document.createElement('div');
        sources.className = 'sources';
        list.forEach((source, index) => {
            const item = document.createElement('div');
            item.className = 'source-item';
            item.innerHTML = `
                <div class="source-top">
                    <b>[${index + 1}] ${escapeHtml(source.fileName || '未知文档')}${source.sectionTitle ? ' · ' + escapeHtml(source.sectionTitle) : ''}</b>
                    <span class="source-score">${Number(source.score || 0).toFixed(2)}</span>
                </div>
                <div class="source-snippet">${escapeHtml(plainSnippet(source.snippet, 180))}</div>`;
            sources.append(item);
        });
        return sources;
    }

    function updateAssistantMeta(shell, data) {
        const parts = [];
        if (data.requestId) { parts.push('REQ ' + shortId(data.requestId)); }
        if (data.promptTokens) { parts.push(`TOKEN ${data.promptTokens}/${data.completionTokens || 0}`); }
        if (data.elapsedMs != null) { parts.push(`${data.elapsedMs}ms`); }
        if (data.degraded) { parts.push('DEGRADED'); }
        if (data.refused) { parts.push('REFUSED'); }
        if (data.error) { parts.push('ERROR'); }
        shell.meta.textContent = parts.join(' · ');
        if (data.degraded) { shell.wrapper.classList.add('error'); }
    }

    function clearEmptyState(host) {
        const empty = host.querySelector('.empty-state');
        if (empty) { empty.remove(); }
    }

    /**
     * 决策选项：模型在回答末尾用 [[选项]] 标注，服务端摘成 options。
     * 前端渲染成胶囊按钮，最后固定补一个「其它」让用户自己组织语言。
     */
    /** 业务办理没拿到建议时给三条通用下一步，保证按钮区不空。 */
    const AGENT_FALLBACK_OPTIONS = ['查今日待办', '查库存预警', '查待审批售后'];

    /** 只有业务确实缺资料（检索过但没命中、或回答里明说没找到）才把上传入口推给用户。 */
    function needsDocUpload(data, mode, answerText) {
        if ((mode || state.chatMode) !== 'agent') { return false; }
        const sources = Array.isArray(data && data.sources) ? data.sources : [];
        if (sources.length) { return false; }
        const calls = Array.isArray(data && data.toolCalls) ? data.toolCalls : [];
        const searched = calls.some(call => (call.toolName || call.name || '') === 'searchKnowledge');
        const text = answerText || (data && data.answer) || '';
        return searched || /未找到|没有找到|查不到|未检索到|暂无相关|没有相关/.test(text);
    }

    function renderOptions(shell, options, mode, needsUpload) {
        if (!shell) { return; }
        const isAgent = (mode || state.chatMode) === 'agent';
        let items = Array.isArray(options) ? options.filter(text => text && String(text).trim()) : [];
        if (!items.length) {
            if (!isAgent) { return; }
            items = AGENT_FALLBACK_OPTIONS.slice();
        }
        if (shell.opts) { shell.opts.remove(); }
        const box = document.createElement('div');
        box.className = 'opts';
        box.innerHTML = '<span class="opts-label">下一步建议</span>';
        items.forEach(text => {
            const chip = document.createElement('button');
            chip.type = 'button';
            chip.className = 'opt-chip';
            chip.textContent = text;
            chip.addEventListener('click', () => {
                const input = $('#chatInput');
                if (!input) { return; }
                input.value = text;
                autoGrow(input);
                sendMessage();
            });
            box.append(chip);
        });
        const other = document.createElement('button');
        other.type = 'button';
        other.className = 'opt-chip other';
        other.textContent = '其它（自己补充）';
        other.addEventListener('click', () => {
            const input = $('#chatInput');
            if (!input) { return; }
            input.value = '';
            input.placeholder = '请补充你想选的方案或具体诉求…';
            input.focus();
        });
        box.append(other);
        if (needsUpload) {
            const upload = document.createElement('button');
            upload.type = 'button';
            upload.className = 'opt-chip upload';
            upload.textContent = '上传文档补充资料';
            upload.addEventListener('click', () => {
                const picker = $('#chatFile');
                if (picker) { picker.click(); }
            });
            box.append(upload);
        }
        shell.body.insertBefore(box, shell.meta);
        shell.opts = box;
    }

    function appendUserMessage(host, text) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg user';
        wrapper.innerHTML = '<div class="avatar">YOU</div>';
        const body = document.createElement('div');
        body.className = 'msg-body';
        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        bubble.textContent = text;
        const meta = document.createElement('div');
        meta.className = 'msg-meta';
        meta.textContent = `${state.tenant} · ${state.user}`;
        body.append(bubble, meta);
        wrapper.append(body);
        host.append(wrapper);
        host.scrollTop = host.scrollHeight;
    }

    function appendTyping(host) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant';
        wrapper.innerHTML = '<div class="avatar">AI</div><div class="msg-body"><div class="bubble typing"><span></span><span></span><span></span></div></div>';
        host.append(wrapper);
        host.scrollTop = host.scrollHeight;
        return wrapper;
    }

    function appendAssistantMessage(host, data) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant' + (data.degraded ? ' error' : '');
        wrapper.innerHTML = '<div class="avatar">AI</div>';

        const body = document.createElement('div');
        body.className = 'msg-body';

        if (data.intentLabel || data.engine) {
            const route = document.createElement('div');
            route.className = 'route-chip hidden';
            body.append(route);
            applyRoute({ route }, data);
        }

        if (Array.isArray(data.toolCalls) && data.toolCalls.length) {
            body.append(renderToolStrip(data.toolCalls));
        }

        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        bubble.innerHTML = renderMarkdown(data.answer || '');
        body.append(bubble);

        if (Array.isArray(data.sources) && data.sources.length) {
            const sources = document.createElement('div');
            sources.className = 'sources';
            data.sources.forEach((source, index) => {
                const item = document.createElement('div');
                item.className = 'source-item';
                item.innerHTML = `
                    <div class="source-top">
                        <b>[${index + 1}] ${escapeHtml(source.fileName || '未知文档')}${source.sectionTitle ? ' · ' + escapeHtml(source.sectionTitle) : ''}</b>
                        <span class="source-score">${Number(source.score || 0).toFixed(2)}</span>
                    </div>
                    <div class="source-snippet">${escapeHtml(source.snippet || '')}</div>`;
                sources.append(item);
            });
            body.append(sources);
        }

        const meta = document.createElement('div');
        meta.className = 'msg-meta';
        const parts = [];
        if (data.requestId) { parts.push('REQ ' + shortId(data.requestId)); }
        if (data.promptTokens) { parts.push(`TOKEN ${data.promptTokens}/${data.completionTokens || 0}`); }
        if (data.elapsedMs != null) { parts.push(`${data.elapsedMs}ms`); }
        if (data.degraded) { parts.push('DEGRADED'); }
        if (data.refused) { parts.push('REFUSED'); }
        meta.textContent = parts.join(' · ');
        body.append(meta);

        wrapper.append(body);
        host.append(wrapper);
        host.scrollTop = host.scrollHeight;
        if ((data.mode || state.chatMode) === 'agent' || (Array.isArray(data.options) && data.options.length)) {
            renderOptions({ body, meta }, data.options, data.mode || state.chatMode,
                needsDocUpload(data, data.mode || state.chatMode, data.answer));
        }
    }

    function appendErrorMessage(host, message) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant error';
        wrapper.innerHTML = '<div class="avatar">!</div>';
        const body = document.createElement('div');
        body.className = 'msg-body';
        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        bubble.textContent = '请求失败：' + message;
        body.append(bubble);
        wrapper.append(body);
        host.append(wrapper);
        host.scrollTop = host.scrollHeight;
    }

    /* ---------------- 统计 ---------------- */
    function bindStats() {
        $('#quotaForm').addEventListener('submit', async event => {
            event.preventDefault();
            const userId = $('#quotaUser').value.trim() || state.user;
            const host = $('#quotaResult');
            host.innerHTML = '<span class="muted">查询中…</span>';
            try {
                const quota = await api(`/api/admin/quota?userId=${encodeURIComponent(userId)}`);
                host.innerHTML = `
                    <div class="quota-grid">
                        <div class="quota-item"><span>REQUESTS</span><b>${quota.requests} / ${quota.requestLimit}</b></div>
                        <div class="quota-item"><span>TOKENS</span><b>${formatNumber(quota.tokens)} / ${formatNumber(quota.tokenLimit)}</b></div>
                    </div>`;
            } catch (error) {
                host.innerHTML = `<span class="muted">${escapeHtml(error.message)}</span>`;
            }
        });
    }

    async function loadStats() {
        try {
            const stats = await api('/api/admin/stats/today');
            state.stats = stats;
            state.statsError = null;
            if (stats && $('#sCalls')) {
                renderStats(stats);
            }
        } catch (error) {
            // 非管理员或 AI 服务暂不可用时，页面给出明确提示，而不是一排「—」
            state.stats = null;
            state.statsError = error.message;
            if (state.page === 'stats') {
                renderStatsUnavailable(error.message);
            }
        } finally {
            renderOverviewKpis();
        }
    }

    function renderStatsUnavailable(message) {
        ['#sCalls', '#sPrompt', '#sCompletion', '#sCost'].forEach(selector => {
            const node = $(selector);
            if (node) { node.textContent = '—'; }
        });
        const updated = $('#statsUpdated');
        if (updated) { updated.textContent = '暂不可用'; }
        const bars = $('#sceneBars');
        if (bars) { bars.innerHTML = `<div class="empty-hint">${escapeHtml(message)}</div>`; }
        const users = $('#userTokens');
        if (users) { users.innerHTML = '<div class="empty-hint">运营统计只对管理员开放，租户内的调用明细请查「额度查询」。</div>'; }
    }

    function renderStats(stats) {
        $('#sCalls').textContent = formatNumber(stats.calls);
        $('#sPrompt').textContent = formatNumber(stats.promptTokens);
        $('#sCompletion').textContent = formatNumber(stats.completionTokens);
        $('#sCost').textContent = formatCost(stats.cost);
        $('#statsUpdated').textContent = 'UPDATED ' + new Date().toLocaleTimeString('zh-CN', { hour12: false });

        const scenes = stats.callsByScene || {};
        const max = Math.max(1, ...Object.values(scenes));
        const entries = Object.entries(scenes);
        const sceneLabel = { unified: '统一问答', unified_stream: '统一问答 · 流式', agent: '业务 Agent', rag: '知识问答', chat: '闲聊直答' };
        $('#sceneBars').innerHTML = entries.length
            ? entries.map(([scene, count]) => `
                <div class="scene-row">
                    <span>${escapeHtml(sceneLabel[scene] || String(scene).toUpperCase())}</span>
                    <div class="scene-track">
                        <div class="scene-fill ${scene.startsWith('unified') || scene === 'agent' ? 'gold' : ''}" style="width:${Math.max(6, Math.round(count / max * 100))}%"></div>
                    </div>
                    <b>${count}</b>
                </div>`).join('')
            : '<div class="empty-hint">今天还没有模型调用。</div>';

        const users = Object.entries(stats.tokensByUser || {}).sort((a, b) => b[1] - a[1]);
        $('#userTokens').innerHTML = users.length
            ? users.map(([user, tokens]) => `
                <div class="user-row"><span>${escapeHtml(user)}</span><b>${formatNumber(tokens)}</b></div>`).join('')
            : '<div class="empty-hint">暂无用户 Token 数据。</div>';
    }

    function renderOverviewKpis() {
        const docs = state.docs || [];
        const chunks = docs.reduce((sum, doc) => sum + (doc.chunkCount || 0), 0);
        const setText = (selector, text) => {
            const node = $(selector);
            if (node) { node.textContent = text; }
        };
        setText('#asDocs', formatNumber(docs.length));
        setText('#asChunks', formatNumber(chunks));
        if (state.stats) {
            setText('#asCalls', formatNumber(state.stats.calls));
        }
        const strip = $('#knowledgeStrip');
        if (strip) {
            strip.innerHTML = `
                <button class="strip-item" data-goto="knowledge">
                    <span>知识文档</span><b>${formatNumber(docs.length)}</b><small>继续上传与管理</small>
                </button>
                <button class="strip-item" data-goto="chat" data-chat-mode="kb">
                    <span>知识问答</span><b>RAG</b><small>带来源的答案</small>
                </button>
                <button class="strip-item" data-goto="chat" data-chat-mode="agent">
                    <span>业务办理</span><b>Tools</b><small>查单据·库存·审批</small>
                </button>`;
            $$('#knowledgeStrip [data-goto]').forEach(button => {
                button.addEventListener('click', () => {
                    if (button.dataset.chatMode) { setChatMode(button.dataset.chatMode); }
                    navigate(button.dataset.goto);
                });
            });
        }
    }

    /* ---------------- 业务后台 + 智能助手融合 ---------------- */
    const ORDER_STATUS = {
        NEW: { cls: 'pending', label: '待支付' },
        PAID: { cls: 'info', label: '已支付' },
        SHIPPED: { cls: 'info', label: '已发货' },
        COMPLETED: { cls: 'ready', label: '已完成' },
        CANCELLED: { cls: 'muted', label: '已取消' }
    };
    const AFTER_STATUS = {
        PENDING: { cls: 'pending', label: '待审批' },
        APPROVED: { cls: 'ready', label: '已通过' },
        REJECTED: { cls: 'failed', label: '已驳回' }
    };
    const APPROVAL_STATUS = AFTER_STATUS;
    const PRODUCT_STATUS = {
        ON_SALE: { cls: 'ready', label: '在售' },
        OFF_SALE: { cls: 'muted', label: '已下架' }
    };
    const AFTER_TYPE = { RETURN: '退货', REFUND: '退款', EXCHANGE: '换货' };
    const CUSTOMER_LEVEL = { NORMAL: '普通', VIP: 'VIP', SVIP: 'SVIP' };
    const AGENT_TOOLS = [
        { name: 'queryOrderStatus', label: '查单据' },
        { name: 'queryOrders', label: '查单据列表' },
        { name: 'queryPendingTasks', label: '查待办' },
        { name: 'queryCustomerProfile', label: '查客户' },
        { name: 'queryRule', label: '查业务规则' },
        { name: 'queryInventory', label: '查库存' },
        { name: 'queryApprovalTask', label: '查审批' },
        { name: 'searchKnowledge', label: '查知识库' },
        { name: 'evaluateReturn', label: '退货评估' },
        { name: 'createApprovalTask', label: '创建审批任务', write: true },
        { name: 'createReturnRequest', label: '创建退货单', write: true }
    ];

    function statusPill(map, value) {
        const info = map[value] || { cls: 'muted', label: value || '—' };
        return `<span class="status-chip ${info.cls}">${escapeHtml(info.label)}</span>`;
    }

    function formatMoney(value) {
        const number = Number(value || 0);
        return '¥' + number.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    }

    function bindCommerce() {
        $('#orderFilter').addEventListener('submit', event => {
            event.preventDefault();
            state.commerce.orderFilter.keyword = $('#orderKeyword').value.trim();
            state.commerce.orderFilter.status = $('#orderStatus').value;
            loadOrders();
        });
        $('#orderFilterReset').addEventListener('click', () => {
            $('#orderKeyword').value = '';
            $('#orderStatus').value = '';
            state.commerce.orderFilter.keyword = '';
            state.commerce.orderFilter.status = '';
            loadOrders();
        });
        $('#orderRefresh').addEventListener('click', () => loadOrders());
        $('#orderCreateBtn').addEventListener('click', openOrderForm);
        $('#orderTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            handleOrderAction(button.dataset.action, button.dataset.no);
        });
        $('#recentOrders').addEventListener('click', event => {
            const row = event.target.closest('[data-no]');
            if (row) { openOrderDetail(row.dataset.no); }
        });

        $('#productRefresh').addEventListener('click', () => loadProducts());
        $('#productCreateBtn').addEventListener('click', () => openProductForm(null));
        $('#productTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            if (button.dataset.action === 'toggle') {
                toggleProduct(button.dataset.id, button.dataset.status);
            }
            if (button.dataset.action === 'edit') {
                openProductForm(button.dataset.id);
            }
        });

        $('#customerRefresh').addEventListener('click', () => loadCustomers());
        $('#customerCreateBtn').addEventListener('click', openCustomerForm);
        $('#customerTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            if (button.dataset.action === 'detail') { openCustomerProfile(button.dataset.id); }
        });

        $('#afterSaleFilter').addEventListener('change', event => {
            state.commerce.afterSaleStatus = event.target.value;
            loadAfterSales();
        });
        $('#afterSaleRefresh').addEventListener('click', () => loadAfterSales());
        $('#afterSaleTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            handleAfterSaleAction(button.dataset.action, button.dataset.no);
        });

        $('#approvalFilter').addEventListener('change', event => {
            state.commerce.approvalStatus = event.target.value;
            loadApprovals();
        });
        $('#approvalRefresh').addEventListener('click', () => loadApprovals());
        $('#approvalTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            handleApprovalAction(button.dataset.action, button.dataset.no);
        });

        $('#ruleRefresh').addEventListener('click', () => loadRules());
        $('#ruleCreateBtn').addEventListener('click', () => openRuleForm(null));
        $('#ruleTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            if (button.dataset.action === 'edit') { openRuleForm(button.dataset.id); }
            if (button.dataset.action === 'delete') { deleteRule(button.dataset.id); }
        });

        const assist = $('#assistForm');
        assist.addEventListener('submit', event => {
            event.preventDefault();
            askAgent($('#assistInput').value.trim());
        });
        $$('#page-overview [data-assist]').forEach(button => {
            button.addEventListener('click', () => askAgent(button.dataset.assist));
        });

        $('#agentContextView').addEventListener('click', () => {
            if (state.commerce.agentOrder) { openOrderDetail(state.commerce.agentOrder); }
        });
        $('#agentContextClear').addEventListener('click', () => {
            state.commerce.agentOrder = '';
            renderAgentContext();
        });
    }

    async function loadWorkbench() {
        loadCommerceSummary();
        loadRecentOrders();
        try {
            state.docs = await api('/api/doc/list');
        } catch (ignored) {
            state.docs = [];
        }
        renderOverviewKpis();
        loadStats();
    }

    async function loadCommerceSummary() {
        const seq = ++state.commerce.seq.summary;
        try {
            const summary = await api('/api/dashboard/summary');
            if (seq !== state.commerce.seq.summary) { return; }
            state.commerce.summary = summary;
            renderCommerceSummary(summary);
        } catch (error) {
            if (state.page === 'overview') { toast(error.message, 'error'); }
        }
    }

    function renderCommerceSummary(summary) {
        const status = summary.orderByStatus || {};
        const pending = Number(summary.afterSalePending || 0) + Number(summary.approvalPending || 0);
        $('#kpiOrders').textContent = formatNumber(summary.orderTotal);
        $('#kpiOrdersSub').textContent = `待支付 ${formatNumber(status.NEW || 0)} · 已支付 ${formatNumber(status.PAID || 0)}`;
        $('#kpiGmv').textContent = formatMoney(summary.gmv);
        $('#kpiOnSale').textContent = formatNumber(summary.productOnSale);
        $('#kpiPending').textContent = formatNumber(pending);
        $('#kpiPendingSub').textContent = `售后 ${formatNumber(summary.afterSalePending || 0)} · 审批 ${formatNumber(summary.approvalPending || 0)}`;

        const todos = [];
        if (Number(summary.afterSalePending || 0) > 0) {
            todos.push(`<li><button data-goto="aftersale"><span class="todo-dot gold"></span><b>${summary.afterSalePending} 张售后单待审</b><small>通过或驳回后进入退款</small></button></li>`);
        }
        if (Number(summary.approvalPending || 0) > 0) {
            todos.push(`<li><button data-goto="approvals"><span class="todo-dot danger"></span><b>${summary.approvalPending} 个审批待处理</b><small>超过 500 元需二级审批</small></button></li>`);
        }
        if (Number(status.NEW || 0) > 0) {
            todos.push(`<li><button data-goto="orders"><span class="todo-dot info"></span><b>${status.NEW} 笔订单待支付</b><small>可催付或取消释放库存</small></button></li>`);
        }
        if (!todos.length) {
            todos.push('<li><div class="todo-empty">当前没有待办，订单与售后都已处理完。</div></li>');
        }
        $('#todoList').innerHTML = todos.join('');
        $$('#todoList [data-goto]').forEach(button => {
            button.addEventListener('click', () => navigate(button.dataset.goto));
        });
    }

    async function loadRecentOrders() {
        try {
            const orders = await api('/api/order');
            state.commerce.orders = orders || [];
            renderRecentOrders();
            if (state.page === 'orders') { renderOrders(); }
        } catch (error) {
            $('#recentOrders').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
        }
    }

    function renderRecentOrders() {
        const host = $('#recentOrders');
        if (!host) { return; }
        const orders = state.commerce.orders.slice(0, 5);
        if (!orders.length) {
            host.innerHTML = '<div class="empty-hint">还没有订单，先新建一笔试试。</div>';
            return;
        }
        host.innerHTML = orders.map(order => `
            <button class="recent-order" data-no="${escapeHtml(order.orderNo)}">
                <span class="recent-no">${escapeHtml(order.orderNo)}</span>
                <span class="recent-cust">${escapeHtml(order.customerName || '—')}</span>
                <span class="recent-amt">${formatMoney(order.amount)}</span>
                ${statusPill(ORDER_STATUS, order.status)}
                <span class="recent-time">${formatTime(order.createTime)}</span>
            </button>`).join('');
    }

    async function loadOrders() {
        const seq = ++state.commerce.seq.orders;
        const { keyword, status } = state.commerce.orderFilter;
        const query = new URLSearchParams();
        if (keyword) { query.set('keyword', keyword); }
        if (status) { query.set('status', status); }
        try {
            const orders = await api('/api/order' + (query.toString() ? '?' + query : ''));
            if (seq !== state.commerce.seq.orders) { return; }
            state.commerce.orders = orders || [];
            renderOrders();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderOrders() {
        const host = $('#orderTable');
        if (!host) { return; }
        const orders = state.commerce.orders;
        $('#orderCount').textContent = orders.length;
        if (!orders.length) {
            host.innerHTML = '<div class="empty-hint">没有符合条件的订单。</div>';
            return;
        }
        const rows = orders.map(order => {
            const actions = [];
            actions.push(`<button class="mini-btn" data-action="detail" data-no="${escapeHtml(order.orderNo)}">详情</button>`);
            if (order.status === 'NEW') {
                actions.push(`<button class="mini-btn" data-action="pay" data-no="${escapeHtml(order.orderNo)}">收款</button>`);
            }
            if (order.status === 'PAID') {
                actions.push(`<button class="mini-btn" data-action="ship" data-no="${escapeHtml(order.orderNo)}">发货</button>`);
            }
            if (order.status === 'SHIPPED') {
                actions.push(`<button class="mini-btn" data-action="complete" data-no="${escapeHtml(order.orderNo)}">完成</button>`);
            }
            if (order.status === 'NEW' || order.status === 'PAID') {
                actions.push(`<button class="mini-btn danger" data-action="cancel" data-no="${escapeHtml(order.orderNo)}">取消</button>`);
            }
            actions.push(`<button class="mini-btn agent" data-action="agent" data-no="${escapeHtml(order.orderNo)}">问 Agent</button>`);
            return `
                <div class="data-row order-grid">
                    <span class="cell-strong c-no">${escapeHtml(order.orderNo)}</span>
                    <span class="c-cust">${escapeHtml(order.customerName || '—')}</span>
                    <span class="c-amt">${formatMoney(order.amount)}</span>
                    <span class="c-status">${statusPill(ORDER_STATUS, order.status)}</span>
                    <span class="c-channel">${escapeHtml(order.channel || '—')}</span>
                    <span class="c-time">${formatTime(order.createTime)}</span>
                    <span class="row-actions c-actions">${actions.join('')}</span>
                </div>`;
        }).join('');
        host.innerHTML = `
            <div class="data-head order-grid">
                <span>单号</span><span>客户</span><span>金额</span><span>状态</span><span>渠道</span><span>创建时间</span><span class="ta-right">操作</span>
            </div>${rows}`;
    }

    async function handleOrderAction(action, orderNo) {
        if (!orderNo) { return; }
        if (action === 'detail') { openOrderDetail(orderNo); return; }
        if (action === 'agent') {
            handoffToAgent(orderNo);
            return;
        }
        const verbs = { pay: ['确认收款', '确认已收到该订单款项？'], ship: ['确认发货', '确认商品已出库并发货？'], complete: ['确认完成', '确认该订单已签收完成？'], cancel: ['取消订单', '取消后库存会回滚，确定取消？'] };
        const meta = verbs[action];
        if (!meta) { return; }
        const confirmed = await confirmDialog(meta[0], `${orderNo}：${meta[1]}`);
        if (!confirmed) { return; }
        try {
            await api(`/api/order/${encodeURIComponent(orderNo)}/${action}`, { method: 'POST' });
            toast('订单状态已更新');
            await loadOrders();
            if (state.page === 'overview') { loadCommerceSummary(); loadRecentOrders(); }
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function openOrderDetail(orderNo) {
        showModal();
        $('#modalTitle').textContent = '订单 ' + orderNo;
        $('#modalBody').innerHTML = '<div class="empty-hint">加载中…</div>';
        let detail;
        try {
            detail = await api(`/api/order/${encodeURIComponent(orderNo)}`);
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        const order = detail.order || {};
        const items = detail.items || [];
        const itemRows = items.length
            ? items.map(item => `
                <div class="detail-item">
                    <span>${escapeHtml(item.productName || item.sku)}</span>
                    <span>${escapeHtml(item.sku)}</span>
                    <span>${item.qty} 件</span>
                    <span>${formatMoney(item.amount)}</span>
                </div>`).join('')
            : '<div class="empty-hint">没有明细记录。</div>';
        const canPay = order.status === 'NEW';
        const canShip = order.status === 'PAID';
        const canComplete = order.status === 'SHIPPED';
        const canCancel = order.status === 'NEW' || order.status === 'PAID';
        $('#modalBody').innerHTML = `
            <div class="detail-grid">
                <div><span>状态</span><b>${statusPill(ORDER_STATUS, order.status)}</b></div>
                <div><span>金额</span><b>${formatMoney(order.amount)}</b></div>
                <div><span>客户</span><b>${escapeHtml(order.customerName || '—')}</b></div>
                <div><span>渠道</span><b>${escapeHtml(order.channel || '—')}</b></div>
                <div><span>创建时间</span><b>${formatTime(order.createTime)}</b></div>
                <div><span>备注</span><b>${escapeHtml(order.remark || '—')}</b></div>
            </div>
            <h4 class="detail-title">商品明细</h4>
            <div class="detail-items">${itemRows}</div>
            <div class="detail-actions">
                ${canPay ? '<button class="btn ghost small" data-detail="pay">确认收款</button>' : ''}
                ${canShip ? '<button class="btn ghost small" data-detail="ship">发货</button>' : ''}
                ${canComplete ? '<button class="btn ghost small" data-detail="complete">完成</button>' : ''}
                ${canCancel ? '<button class="btn ghost small danger-text" data-detail="cancel">取消订单</button>' : ''}
                <button class="btn primary small" data-detail="agent">让 Agent 评估退货</button>
            </div>`;
        $$('#modalBody [data-detail]').forEach(button => {
            button.addEventListener('click', async () => {
                const action = button.dataset.detail;
                if (action === 'agent') {
                    closeModal();
                    handoffToAgent(orderNo, `查一下订单 ${orderNo} 的状态，并评估能否退货`);
                    return;
                }
                const confirmed = await confirmDialog('确认操作', `对订单 ${orderNo} 执行「${button.textContent.trim()}」？`);
                if (!confirmed) { return; }
                try {
                    await api(`/api/order/${encodeURIComponent(orderNo)}/${action}`, { method: 'POST' });
                    toast('订单状态已更新');
                    closeModal();
                    await loadOrders();
                    if (state.page === 'overview') { loadCommerceSummary(); loadRecentOrders(); }
                } catch (error) {
                    toast(error.message, 'error');
                }
            });
        });
    }

    async function openOrderForm() {
        showModal();
        $('#modalTitle').textContent = '新建订单';
        $('#modalBody').innerHTML = '<div class="empty-hint">加载商品与客户…</div>';
        let customers = state.commerce.customers;
        let products = state.commerce.products;
        try {
            if (!customers.length) { customers = await api('/api/customer'); }
            if (!products.length) { products = await api('/api/product'); }
            state.commerce.customers = customers || [];
            state.commerce.products = products || [];
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        const customerOptions = ['<option value="">散客 / 临时客户</option>']
            .concat((customers || []).map(c => `<option value="${c.id}" data-name="${escapeHtml(c.name)}">${escapeHtml(c.name)} · ${escapeHtml(c.phone || '')}</option>`))
            .join('');
        const productOptions = (products || [])
            .filter(p => p.status !== 'OFF_SALE')
            .map(p => `<option value="${escapeHtml(p.sku)}" data-price="${p.price}">${escapeHtml(p.name)} · ${escapeHtml(p.sku)} · ${formatMoney(p.price)} · 库存 ${p.stock}</option>`)
            .join('');
        $('#modalBody').innerHTML = `
            <form class="modal-form" id="orderForm">
                <label>客户<select name="customerId" id="orderCustomer">${customerOptions}</select></label>
                <div class="form-row">
                    <label>渠道<input name="channel" placeholder="小程序 / App / 官网" value="小程序"></label>
                    <label>备注<input name="remark" placeholder="可选"></label>
                </div>
                <div class="detail-title">商品明细</div>
                <div class="order-items" id="orderItems">
                    <div class="order-item-row">
                        <select class="item-sku" aria-label="商品">${productOptions}</select>
                        <input class="item-qty" type="number" min="1" value="1" aria-label="数量">
                        <button type="button" class="mini-btn danger" data-remove-item>移除</button>
                    </div>
                </div>
                <button type="button" class="link-btn" id="addOrderItem">+ 添加一行</button>
                <div class="form-actions">
                    <button type="button" class="btn ghost small" id="orderFormCancel">取消</button>
                    <button type="submit" class="btn primary small">创建订单</button>
                </div>
            </form>`;
        const itemsHost = $('#orderItems');
        $('#addOrderItem').addEventListener('click', () => {
            const row = document.createElement('div');
            row.className = 'order-item-row';
            row.innerHTML = `<select class="item-sku" aria-label="商品">${productOptions}</select>
                <input class="item-qty" type="number" min="1" value="1" aria-label="数量">
                <button type="button" class="mini-btn danger" data-remove-item>移除</button>`;
            itemsHost.append(row);
        });
        itemsHost.addEventListener('click', event => {
            const remove = event.target.closest('[data-remove-item]');
            if (!remove) { return; }
            if (itemsHost.children.length === 1) { toast('至少保留一行明细', 'error'); return; }
            remove.closest('.order-item-row').remove();
        });
        $('#orderFormCancel').addEventListener('click', closeModal);
        $('#orderForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = event.target;
            const items = $$('.order-item-row', form).map(row => ({
                sku: $('.item-sku', row).value,
                qty: Number($('.item-qty', row).value || 0)
            })).filter(item => item.sku && item.qty > 0);
            if (!items.length) { toast('请至少选择一个商品', 'error'); return; }
            const customerSelect = $('#orderCustomer');
            const customerId = customerSelect.value ? Number(customerSelect.value) : null;
            const customerName = customerId
                ? (customerSelect.selectedOptions[0].dataset.name || '')
                : (form.customerName?.value || '散客');
            const submit = form.querySelector('button[type="submit"]');
            submit.disabled = true;
            try {
                const order = await api('/api/order', {
                    method: 'POST',
                    body: {
                        customerId,
                        customerName,
                        channel: form.channel.value.trim() || '手工建单',
                        remark: form.remark.value.trim(),
                        items
                    }
                });
                closeModal();
                toast(`订单 ${order.orderNo} 已创建`);
                if (state.page !== 'orders') { navigate('orders'); } else { loadOrders(); }
                loadCommerceSummary();
            } catch (error) {
                toast(error.message, 'error');
            } finally {
                submit.disabled = false;
            }
        });
    }

    async function loadProducts() {
        const seq = ++state.commerce.seq.products;
        try {
            const products = await api('/api/product');
            if (seq !== state.commerce.seq.products) { return; }
            state.commerce.products = products || [];
            renderProducts();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderProducts() {
        const host = $('#productTable');
        if (!host) { return; }
        const products = state.commerce.products;
        $('#productCount').textContent = products.length;
        if (!products.length) {
            host.innerHTML = '<div class="empty-hint">还没有商品。</div>';
            return;
        }
        host.innerHTML = `
            <div class="data-head product-grid">
                <span>SKU</span><span>商品</span><span>类目</span><span>价格</span><span>库存</span><span>状态</span><span class="ta-right">操作</span>
            </div>` + products.map(product => `
            <div class="data-row product-grid">
                <span class="cell-strong">${escapeHtml(product.sku)}</span>
                <span>${escapeHtml(product.name)}</span>
                <span>${escapeHtml(product.category || '—')}</span>
                <span>${formatMoney(product.price)}</span>
                <span class="${product.stock <= 20 ? 'stock-low' : ''}">${formatNumber(product.stock)}</span>
                <span>${statusPill(PRODUCT_STATUS, product.status)}</span>
                <span class="row-actions">
                    <button class="mini-btn" data-action="edit" data-id="${product.id}">编辑</button>
                    <button class="mini-btn" data-action="toggle" data-id="${product.id}" data-status="${product.status}">${product.status === 'ON_SALE' ? '下架' : '上架'}</button>
                </span>
            </div>`).join('');
    }

    async function toggleProduct(id, status) {
        const next = status === 'ON_SALE' ? 'OFF_SALE' : 'ON_SALE';
        const confirmed = await confirmDialog('调整上下架', `确定要${next === 'ON_SALE' ? '上架' : '下架'}该商品吗？`);
        if (!confirmed) { return; }
        try {
            await api(`/api/product/${id}/status?status=${next}`, { method: 'POST' });
            toast('商品状态已更新');
            loadProducts();
            loadCommerceSummary();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function openProductForm(id) {
        const product = id ? state.commerce.products.find(item => String(item.id) === String(id)) : null;
        showModal();
        $('#modalTitle').textContent = product ? '编辑商品' : '新建商品';
        $('#modalBody').innerHTML = `
            <form class="modal-form" id="productForm">
                <div class="form-row">
                    <label>SKU<input name="sku" required placeholder="SKU-F600" value="${escapeHtml(product ? product.sku : '')}" ${product ? 'readonly' : ''}></label>
                    <label>类目<input name="category" placeholder="家居 / 数码" value="${escapeHtml(product ? product.category || '' : '')}"></label>
                </div>
                <label>名称<input name="name" required placeholder="商品名称" value="${escapeHtml(product ? product.name : '')}"></label>
                <div class="form-row">
                    <label>价格<input name="price" type="number" min="0" step="0.01" value="${product ? Number(product.price || 0) : 0}"></label>
                    <label>库存<input name="stock" type="number" min="0" value="${product ? Number(product.stock || 0) : 0}"></label>
                </div>
                <label>状态<select name="status">
                    <option value="ON_SALE" ${product && product.status === 'ON_SALE' ? 'selected' : ''}>在售</option>
                    <option value="OFF_SALE" ${product && product.status === 'OFF_SALE' ? 'selected' : ''}>下架</option>
                </select></label>
                <div class="form-actions">
                    <button type="button" class="btn ghost small" id="productCancel">取消</button>
                    <button type="submit" class="btn primary small">${product ? '保存修改' : '创建商品'}</button>
                </div>
            </form>`;
        $('#productCancel').addEventListener('click', closeModal);
        $('#productForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = event.target;
            const body = {
                sku: form.sku.value.trim(),
                name: form.name.value.trim(),
                category: form.category.value.trim(),
                price: Number(form.price.value || 0),
                stock: Number(form.stock.value || 0),
                status: form.status.value
            };
            try {
                if (product) {
                    await api(`/api/product/${product.id}`, { method: 'PUT', body });
                } else {
                    await api('/api/product', { method: 'POST', body });
                }
                closeModal();
                toast(product ? '商品已更新' : '商品已创建');
                loadProducts();
                loadCommerceSummary();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    async function loadCustomers() {
        const seq = ++state.commerce.seq.customers;
        try {
            const customers = await api('/api/customer');
            if (seq !== state.commerce.seq.customers) { return; }
            state.commerce.customers = customers || [];
            renderCustomers();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderCustomers() {
        const host = $('#customerTable');
        if (!host) { return; }
        const customers = state.commerce.customers;
        $('#customerCount').textContent = customers.length;
        if (!customers.length) {
            host.innerHTML = '<div class="empty-hint">还没有客户档案。</div>';
            return;
        }
        host.innerHTML = `
            <div class="data-head customer-grid">
                <span>客户</span><span>手机号</span><span>等级</span><span>累计订单</span><span>累计金额</span><span>标签</span><span class="ta-right">操作</span>
            </div>` + customers.map(customer => `
            <div class="data-row customer-grid">
                <span class="cell-strong">${escapeHtml(customer.name)}</span>
                <span class="mono-cell">${escapeHtml(customer.phone || '—')}</span>
                <span><span class="tag-pill">${escapeHtml(CUSTOMER_LEVEL[customer.level] || customer.level || '—')}</span></span>
                <span>${formatNumber(customer.totalOrders)}</span>
                <span>${formatMoney(customer.totalAmount)}</span>
                <span class="muted-cell">${escapeHtml(customer.tags || '—')}</span>
                <span class="row-actions">
                    <button class="mini-btn" data-action="detail" data-id="${customer.id}">详情</button>
                </span>
            </div>`).join('');
    }

    function openCustomerForm() {
        showModal();
        $('#modalTitle').textContent = '新建客户';
        $('#modalBody').innerHTML = `
            <form class="modal-form" id="customerForm">
                <label>姓名<input name="name" required placeholder="客户姓名"></label>
                <div class="form-row">
                    <label>手机号<input name="phone" placeholder="13800000000"></label>
                    <label>等级<select name="level"><option value="NORMAL">普通</option><option value="VIP">VIP</option><option value="SVIP">SVIP</option></select></label>
                </div>
                <label>标签<input name="tags" placeholder="高价值,老客"></label>
                <div class="form-actions">
                    <button type="button" class="btn ghost small" id="customerCancel">取消</button>
                    <button type="submit" class="btn primary small">创建客户</button>
                </div>
            </form>`;
        $('#customerCancel').addEventListener('click', closeModal);
        $('#customerForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = event.target;
            try {
                await api('/api/customer', {
                    method: 'POST',
                    body: {
                        name: form.name.value.trim(),
                        phone: form.phone.value.trim(),
                        level: form.level.value,
                        tags: form.tags.value.trim()
                    }
                });
                closeModal();
                toast('客户已创建');
                loadCustomers();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    async function openCustomerProfile(id) {
        showModal();
        $('#modalTitle').textContent = '客户档案';
        $('#modalBody').innerHTML = '<div class="empty-hint">加载中…</div>';
        let data;
        try {
            data = await api(`/api/customer/${id}/profile`);
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        const customer = data.customer || {};
        const orders = data.orders || [];
        const afterSales = data.afterSales || [];
        $('#modalTitle').textContent = '客户档案 · ' + (customer.name || '');
        const orderRows = orders.length
            ? orders.map(order => `
                <div class="detail-item">
                    <span class="cell-strong">${escapeHtml(order.orderNo)}</span>
                    <span>${statusPill(ORDER_STATUS, order.status)}</span>
                    <span>${formatMoney(order.amount)}</span>
                    <span class="c-time">${formatTime(order.createTime)}</span>
                </div>`).join('')
            : '<div class="empty-hint">该客户暂无订单。</div>';
        const afterSaleRows = afterSales.length
            ? afterSales.map(record => `
                <div class="detail-item">
                    <span class="cell-strong">${escapeHtml(record.afterSaleNo)}</span>
                    <span>${escapeHtml(AFTER_TYPE[record.type] || record.type || '—')}</span>
                    <span>${statusPill(AFTER_STATUS, record.status)}</span>
                    <span>${formatMoney(record.amount)}</span>
                </div>`).join('')
            : '<div class="empty-hint">该客户暂无售后记录。</div>';
        $('#modalBody').innerHTML = `
            <div class="detail-grid">
                <div><span>累计订单</span><b>${formatNumber(customer.totalOrders)}</b></div>
                <div><span>累计金额</span><b>${formatMoney(customer.totalAmount)}</b></div>
                <div><span>订单数（明细）</span><b>${formatNumber(data.orderCount || orders.length)}</b></div>
                <div><span>等级</span><b>${escapeHtml(CUSTOMER_LEVEL[customer.level] || customer.level || '—')}</b></div>
            </div>
            <form class="modal-form" id="customerEditForm">
                <div class="form-row">
                    <label>姓名<input name="name" required value="${escapeHtml(customer.name || '')}"></label>
                    <label>手机号<input name="phone" value="${escapeHtml(customer.phone || '')}"></label>
                </div>
                <div class="form-row">
                    <label>等级<select name="level">
                        <option value="NORMAL" ${customer.level === 'NORMAL' ? 'selected' : ''}>普通</option>
                        <option value="VIP" ${customer.level === 'VIP' ? 'selected' : ''}>VIP</option>
                        <option value="SVIP" ${customer.level === 'SVIP' ? 'selected' : ''}>SVIP</option>
                    </select></label>
                    <label>标签<input name="tags" value="${escapeHtml(customer.tags || '')}" placeholder="高价值,老客"></label>
                </div>
                <div class="form-actions">
                    <button type="button" class="btn ghost small" id="customerEditCancel">关闭</button>
                    <button type="submit" class="btn primary small">保存资料</button>
                </div>
            </form>
            <h4 class="detail-title">最近订单</h4>
            <div class="detail-items">${orderRows}</div>
            <h4 class="detail-title">售后记录</h4>
            <div class="detail-items">${afterSaleRows}</div>`;
        $('#customerEditCancel').addEventListener('click', closeModal);
        $('#customerEditForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = event.target;
            try {
                await api(`/api/customer/${id}`, {
                    method: 'PUT',
                    body: {
                        name: form.name.value.trim(),
                        phone: form.phone.value.trim(),
                        level: form.level.value,
                        tags: form.tags.value.trim()
                    }
                });
                closeModal();
                toast('客户资料已更新');
                loadCustomers();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    async function loadAfterSales() {
        const seq = ++state.commerce.seq.afterSales;
        const status = state.commerce.afterSaleStatus;
        try {
            const records = await api('/api/after-sale' + (status ? '?status=' + encodeURIComponent(status) : ''));
            if (seq !== state.commerce.seq.afterSales) { return; }
            state.commerce.afterSales = records || [];
            renderAfterSales();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderAfterSales() {
        const host = $('#afterSaleTable');
        if (!host) { return; }
        const records = state.commerce.afterSales;
        $('#afterSaleCount').textContent = records.length;
        if (!records.length) {
            host.innerHTML = '<div class="empty-hint">没有符合条件的售后单。</div>';
            return;
        }
        host.innerHTML = `
            <div class="data-head aftersale-grid">
                <span>售后单</span><span>订单</span><span>类型</span><span>金额</span><span>状态</span><span>创建时间</span><span class="ta-right">操作</span>
            </div>` + records.map(record => `
            <div class="data-row aftersale-grid">
                <span class="cell-strong">${escapeHtml(record.afterSaleNo)}</span>
                <span>${escapeHtml(record.orderNo)}</span>
                <span>${escapeHtml(AFTER_TYPE[record.type] || record.type || '—')}</span>
                <span>${formatMoney(record.amount)}</span>
                <span>${statusPill(AFTER_STATUS, record.status)}</span>
                <span class="c-time">${formatTime(record.createTime)}</span>
                <span class="row-actions">
                    <button class="mini-btn" data-action="detail" data-no="${escapeHtml(record.afterSaleNo)}">详情</button>
                    ${record.status === 'PENDING'
                        ? `<button class="mini-btn" data-action="approve" data-no="${escapeHtml(record.afterSaleNo)}">通过</button>
                           <button class="mini-btn danger" data-action="reject" data-no="${escapeHtml(record.afterSaleNo)}">驳回</button>`
                        : `<button class="mini-btn" data-action="agent" data-no="${escapeHtml(record.orderNo)}">问 Agent</button>`}
                </span>
            </div>`).join('');
    }

    async function handleAfterSaleAction(action, target) {
        if (action === 'agent') { handoffToAgent(target); return; }
        if (action === 'detail') { openAfterSaleDetail(target); return; }
        if (action !== 'approve' && action !== 'reject') { return; }
        const afterSaleNo = target;
        const confirmed = await confirmDialog(
            action === 'approve' ? '通过售后' : '驳回售后',
            `${afterSaleNo}：${action === 'approve' ? '确认通过并进入退款流程？' : '确认驳回该售后申请？'}`
        );
        if (!confirmed) { return; }
        try {
            const suffix = action === 'reject' ? '?reason=' + encodeURIComponent('人工驳回') : '';
            await api(`/api/after-sale/${encodeURIComponent(afterSaleNo)}/${action}${suffix}`, { method: 'POST' });
            toast('售后状态已更新');
            loadAfterSales();
            loadCommerceSummary();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function formatAfterSaleItems(items) {
        if (!items) { return '—'; }
        try {
            const parsed = JSON.parse(items);
            if (Array.isArray(parsed)) {
                return parsed.map(item => {
                    if (typeof item === 'string') { return item; }
                    const name = item.productName || item.name || item.sku || '';
                    const qty = item.qty != null ? ` × ${item.qty}` : '';
                    return name ? name + qty : JSON.stringify(item);
                }).join('、');
            }
            return String(items);
        } catch (ignored) {
            return String(items);
        }
    }

    async function openAfterSaleDetail(afterSaleNo) {
        showModal();
        $('#modalTitle').textContent = '售后单 ' + afterSaleNo;
        $('#modalBody').innerHTML = '<div class="empty-hint">加载中…</div>';
        let record;
        try {
            record = await api(`/api/after-sale/${encodeURIComponent(afterSaleNo)}`);
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        const pending = record.status === 'PENDING';
        $('#modalBody').innerHTML = `
            <div class="detail-grid">
                <div><span>状态</span><b>${statusPill(AFTER_STATUS, record.status)}</b></div>
                <div><span>类型</span><b>${escapeHtml(AFTER_TYPE[record.type] || record.type || '—')}</b></div>
                <div><span>关联订单</span><b>${escapeHtml(record.orderNo || '—')}</b></div>
                <div><span>退款金额</span><b>${formatMoney(record.amount)}</b></div>
                <div><span>凭证数</span><b>${formatNumber(record.evidenceCount)}</b></div>
                <div><span>审批任务</span><b>${escapeHtml(record.approvalTaskNo || '—')}</b></div>
                <div><span>创建时间</span><b>${formatTime(record.createTime)}</b></div>
                <div><span>更新时间</span><b>${formatTime(record.updateTime)}</b></div>
            </div>
            <h4 class="detail-title">售后原因</h4>
            <div class="detail-text">${escapeHtml(record.reason || '未填写')}</div>
            <h4 class="detail-title">售后商品</h4>
            <div class="detail-text">${escapeHtml(formatAfterSaleItems(record.items))}</div>
            <div class="detail-actions">
                ${pending ? '<button class="btn ghost small" data-detail="approve">通过售后</button><button class="btn ghost small danger-text" data-detail="reject">驳回售后</button>' : ''}
                ${record.orderNo ? '<button class="btn ghost small" data-detail="order">查看订单</button>' : ''}
                <button class="btn primary small" data-detail="agent">问 Agent</button>
            </div>`;
        $$('#modalBody [data-detail]').forEach(button => {
            button.addEventListener('click', async () => {
                const action = button.dataset.detail;
                if (action === 'order') { closeModal(); openOrderDetail(record.orderNo); return; }
                if (action === 'agent') {
                    closeModal();
                    handoffToAgent(record.orderNo, `查一下订单 ${record.orderNo} 的售后处理进展：售后单 ${afterSaleNo}`);
                    return;
                }
                const confirmed = await confirmDialog(
                    action === 'approve' ? '通过售后' : '驳回售后',
                    `${afterSaleNo}：${action === 'approve' ? '确认通过并进入退款流程？' : '确认驳回该售后申请？'}`
                );
                if (!confirmed) { return; }
                try {
                    const suffix = action === 'reject' ? '?reason=' + encodeURIComponent('人工驳回') : '';
                    await api(`/api/after-sale/${encodeURIComponent(afterSaleNo)}/${action}${suffix}`, { method: 'POST' });
                    toast('售后状态已更新');
                    closeModal();
                    loadAfterSales();
                    loadApprovals();
                    loadCommerceSummary();
                } catch (error) {
                    toast(error.message, 'error');
                }
            });
        });
    }

    async function openApprovalDetail(taskNo) {
        showModal();
        $('#modalTitle').textContent = '审批任务 ' + taskNo;
        $('#modalBody').innerHTML = '<div class="empty-hint">加载中…</div>';
        let task;
        try {
            task = await api(`/api/approval/${encodeURIComponent(taskNo)}`);
        } catch (error) {
            $('#modalBody').innerHTML = `<div class="empty-hint">${escapeHtml(error.message)}</div>`;
            return;
        }
        const pending = task.status === 'PENDING';
        $('#modalBody').innerHTML = `
            <div class="detail-grid">
                <div><span>状态</span><b>${statusPill(APPROVAL_STATUS, task.status)}</b></div>
                <div><span>业务类型</span><b>${escapeHtml(task.bizType || '—')}</b></div>
                <div><span>关联单号</span><b>${escapeHtml(task.bizNo || '—')}</b></div>
                <div><span>金额</span><b>${formatMoney(task.amount)}</b></div>
                <div><span>审批人</span><b>${escapeHtml(task.approver || '—')}</b></div>
                <div><span>创建时间</span><b>${formatTime(task.createTime)}</b></div>
            </div>
            <h4 class="detail-title">申请原因</h4>
            <div class="detail-text">${escapeHtml(task.reason || '未填写')}</div>
            <h4 class="detail-title">审批意见</h4>
            <div class="detail-text">${escapeHtml(task.remark || '暂无审批意见')}</div>
            ${pending ? `
            <label class="modal-label">填写审批意见（可选）
                <textarea id="approvalRemark" rows="3" placeholder="例如：金额在授权范围内，同意退款"></textarea>
            </label>
            <div class="detail-actions">
                <button class="btn ghost small" data-detail="approve">通过</button>
                <button class="btn ghost small danger-text" data-detail="reject">驳回</button>
                <button class="btn primary small" data-detail="agent">问 Agent</button>
            </div>` : `
            <div class="detail-actions">
                ${task.bizNo ? '<button class="btn ghost small" data-detail="biz">查看关联单据</button>' : ''}
                <button class="btn primary small" data-detail="agent">问 Agent</button>
            </div>`}`;
        $$('#modalBody [data-detail]').forEach(button => {
            button.addEventListener('click', async () => {
                const action = button.dataset.detail;
                if (action === 'biz') {
                    closeModal();
                    if (String(task.bizType || '').includes('AFTER_SALE') || String(task.bizNo || '').startsWith('AS')) {
                        openAfterSaleDetail(task.bizNo);
                    } else {
                        openOrderDetail(task.bizNo);
                    }
                    return;
                }
                if (action === 'agent') {
                    closeModal();
                    handoffToAgent(task.bizNo, `审批任务 ${taskNo} 关联单据 ${task.bizNo}，帮我核对是否可以审批通过`);
                    return;
                }
                const confirmed = await confirmDialog(
                    action === 'approve' ? '通过审批' : '驳回审批',
                    `${taskNo}：确定要${action === 'approve' ? '通过' : '驳回'}该审批任务吗？关联售后单会同步更新。`
                );
                if (!confirmed) { return; }
                const remarkInput = $('#approvalRemark');
                const remark = remarkInput ? remarkInput.value.trim() : '';
                try {
                    const suffix = remark ? '?remark=' + encodeURIComponent(remark) : '';
                    await api(`/api/approval/${encodeURIComponent(taskNo)}/${action}${suffix}`, { method: 'POST' });
                    toast('审批状态已更新');
                    closeModal();
                    loadApprovals();
                    loadAfterSales();
                    loadCommerceSummary();
                } catch (error) {
                    toast(error.message, 'error');
                }
            });
        });
    }

    async function loadApprovals() {
        const seq = ++state.commerce.seq.approvals;
        const status = state.commerce.approvalStatus;
        try {
            const records = await api('/api/approval' + (status ? '?status=' + encodeURIComponent(status) : ''));
            if (seq !== state.commerce.seq.approvals) { return; }
            state.commerce.approvals = records || [];
            renderApprovals();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderApprovals() {
        const host = $('#approvalTable');
        if (!host) { return; }
        const records = state.commerce.approvals;
        $('#approvalCount').textContent = records.length;
        if (!records.length) {
            host.innerHTML = '<div class="empty-hint">没有符合条件的审批任务。</div>';
            return;
        }
        host.innerHTML = `
            <div class="data-head approval-grid">
                <span>任务号</span><span>业务类型</span><span>关联单号</span><span>金额</span><span>状态</span><span>创建时间</span><span class="ta-right">操作</span>
            </div>` + records.map(record => `
            <div class="data-row approval-grid">
                <span class="cell-strong">${escapeHtml(record.taskNo)}</span>
                <span>${escapeHtml(record.bizType || '—')}</span>
                <span>${escapeHtml(record.bizNo || '—')}</span>
                <span>${formatMoney(record.amount)}</span>
                <span>${statusPill(APPROVAL_STATUS, record.status)}</span>
                <span class="c-time">${formatTime(record.createTime)}</span>
                <span class="row-actions">
                    <button class="mini-btn" data-action="detail" data-no="${escapeHtml(record.taskNo)}">详情</button>
                    ${record.status === 'PENDING'
                        ? `<button class="mini-btn" data-action="approve" data-no="${escapeHtml(record.taskNo)}">通过</button>
                           <button class="mini-btn danger" data-action="reject" data-no="${escapeHtml(record.taskNo)}">驳回</button>`
                        : `<button class="mini-btn" data-action="agent" data-no="${escapeHtml(record.bizNo || '')}">问 Agent</button>`}
                </span>
            </div>`).join('');
    }

    async function handleApprovalAction(action, target) {
        if (action === 'agent') { handoffToAgent(target); return; }
        if (action === 'detail') { openApprovalDetail(target); return; }
        if (action !== 'approve' && action !== 'reject') { return; }
        const taskNo = target;
        const confirmed = await confirmDialog(
            action === 'approve' ? '通过审批' : '驳回审批',
            `${taskNo}：确定要${action === 'approve' ? '通过' : '驳回'}该审批任务吗？`
        );
        if (!confirmed) { return; }
        try {
            await api(`/api/approval/${encodeURIComponent(taskNo)}/${action}`, { method: 'POST' });
            toast('审批状态已更新');
            loadApprovals();
            loadAfterSales();
            loadCommerceSummary();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function loadRules() {
        const seq = ++state.commerce.seq.rules;
        try {
            const rules = await api('/api/rule');
            if (seq !== state.commerce.seq.rules) { return; }
            state.commerce.rules = rules || [];
            renderRules();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderRules() {
        const host = $('#ruleTable');
        if (!host) { return; }
        const rules = state.commerce.rules;
        $('#ruleCount').textContent = rules.length;
        if (!rules.length) {
            host.innerHTML = '<div class="empty-hint">还没有业务规则，新建一条让 Agent 有据可依。</div>';
            return;
        }
        host.innerHTML = `
            <div class="data-head rule-grid">
                <span>规则编码</span><span>标题</span><span>内容</span><span>分类</span><span>状态</span><span class="ta-right">操作</span>
            </div>` + rules.map(rule => `
            <div class="data-row rule-grid">
                <span class="cell-strong mono-cell">${escapeHtml(rule.ruleCode)}</span>
                <span>${escapeHtml(rule.title)}</span>
                <span class="rule-content" title="${escapeHtml(rule.content)}">${escapeHtml(rule.content)}</span>
                <span>${escapeHtml(rule.category || '—')}</span>
                <span>${rule.enabled ? '<span class="status-chip ready">启用</span>' : '<span class="status-chip muted">停用</span>'}</span>
                <span class="row-actions">
                    <button class="mini-btn" data-action="edit" data-id="${rule.id}">编辑</button>
                    <button class="mini-btn danger" data-action="delete" data-id="${rule.id}">删除</button>
                </span>
            </div>`).join('');
    }

    function openRuleForm(id) {
        const rule = id ? state.commerce.rules.find(item => String(item.id) === String(id)) : null;
        showModal();
        $('#modalTitle').textContent = rule ? '编辑规则' : '新建规则';
        $('#modalBody').innerHTML = `
            <form class="modal-form" id="ruleForm">
                <div class="form-row">
                    <label>规则编码<input name="ruleCode" required value="${escapeHtml(rule ? rule.ruleCode : '')}" placeholder="RETURN_WINDOW"></label>
                    <label>分类<input name="category" value="${escapeHtml(rule ? rule.category || '' : '售后')}"></label>
                </div>
                <label>标题<input name="title" required value="${escapeHtml(rule ? rule.title : '')}" placeholder="无理由退货窗口"></label>
                <label>内容<textarea name="content" rows="4" required placeholder="签收后 7 天内可申请无理由退货…">${escapeHtml(rule ? rule.content : '')}</textarea></label>
                <label class="check-line"><input type="checkbox" name="enabled" ${!rule || rule.enabled ? 'checked' : ''}> 启用这条规则</label>
                <div class="form-actions">
                    <button type="button" class="btn ghost small" id="ruleCancel">取消</button>
                    <button type="submit" class="btn primary small">${rule ? '保存修改' : '创建规则'}</button>
                </div>
            </form>`;
        $('#ruleCancel').addEventListener('click', closeModal);
        $('#ruleForm').addEventListener('submit', async event => {
            event.preventDefault();
            const form = event.target;
            const body = {
                ruleCode: form.ruleCode.value.trim(),
                title: form.title.value.trim(),
                content: form.content.value.trim(),
                category: form.category.value.trim(),
                enabled: form.enabled.checked ? 1 : 0
            };
            try {
                if (rule) {
                    await api(`/api/rule/${rule.id}`, { method: 'PUT', body });
                } else {
                    await api('/api/rule', { method: 'POST', body });
                }
                closeModal();
                toast(rule ? '规则已更新' : '规则已创建');
                loadRules();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    async function deleteRule(id) {
        const rule = state.commerce.rules.find(item => String(item.id) === String(id));
        const confirmed = await confirmDialog('删除规则', `确定删除「${rule ? rule.title : id}」？删除后 Agent 将不再引用。`);
        if (!confirmed) { return; }
        try {
            await api(`/api/rule/${id}`, { method: 'DELETE' });
            toast('规则已删除');
            loadRules();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function handoffToAgent(orderNo, prompt) {
        if (!orderNo) { toast('没有可带入的单据号', 'error'); return; }
        state.commerce.agentOrder = orderNo;
        setChatMode('agent');
        navigate('chat');
        renderAgentContext();
        const input = $('#chatInput');
        input.value = prompt || `查一下订单 ${orderNo} 的状态`;
        autoGrow(input);
        input.focus();
    }

    function renderAgentContext() {
        const bar = $('#agentContext');
        if (!bar) { return; }
        const orderNo = state.commerce.agentOrder;
        bar.classList.toggle('hidden', !orderNo);
        $('#agentContextOrder').textContent = orderNo || '—';
    }

    async function askAgent(question) {
        const text = (question || '').trim();
        if (!text) { toast('先输入要问的问题', 'error'); return; }
        setChatMode('agent');
        navigate('chat');
        const input = $('#chatInput');
        input.value = text;
        autoGrow(input);
        const select = $('#chatApp');
        if (select && !select.options.length) {
            try { await loadChatApps(); } catch (ignored) { /* 允许不带应用直接提问 */ }
        }
        await sendMessage();
    }

    /* ---------------- 账号管理 ---------------- */
    function bindUsers() {
        $('#userFilter').addEventListener('submit', event => {
            event.preventDefault();
            state.users.page = 1;
            state.users.keyword = $('#userKeyword').value.trim();
            state.users.tenantId = $('#userTenant').value.trim();
            state.users.role = $('#userRole').value;
            state.users.status = $('#userStatus').value;
            loadUsers();
        });
        $('#userFilterReset').addEventListener('click', () => {
            $('#userKeyword').value = '';
            $('#userTenant').value = '';
            $('#userRole').value = '';
            $('#userStatus').value = '';
            state.users.page = 1;
            state.users.keyword = '';
            state.users.tenantId = '';
            state.users.role = '';
            state.users.status = '';
            loadUsers();
        });
        $('#userCreateBtn').addEventListener('click', () => openUserForm(null));
        $('#userAdminTable').addEventListener('click', event => {
            const button = event.target.closest('[data-action]');
            if (!button) { return; }
            const user = state.users.records.find(item => String(item.id) === button.dataset.id);
            if (!user) { return; }
            if (button.dataset.action === 'edit') {
                openUserForm(user);
            } else if (button.dataset.action === 'password') {
                openPasswordForm(user);
            } else if (button.dataset.action === 'toggle') {
                toggleUserStatus(user);
            }
        });
        $('#userPager').addEventListener('click', event => {
            const button = event.target.closest('[data-page]');
            if (!button || button.disabled) { return; }
            state.users.page = Number(button.dataset.page);
            loadUsers();
        });
    }

    async function loadUsers() {
        const query = new URLSearchParams({ page: state.users.page, size: state.users.size });
        if (state.users.keyword) { query.set('keyword', state.users.keyword); }
        if (state.users.tenantId) { query.set('tenantId', state.users.tenantId); }
        if (state.users.role) { query.set('role', state.users.role); }
        if (state.users.status !== '') { query.set('status', state.users.status); }
        try {
            const data = await api('/api/admin/users?' + query.toString());
            state.users.records = data.records || [];
            state.users.total = data.total || 0;
            renderUsers();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderUsers() {
        const host = $('#userAdminTable');
        const users = state.users.records;
        $('#userCount').textContent = state.users.total;
        if (!users.length) {
            host.innerHTML = '<div class="empty-hint">没有匹配的账号。</div>';
            renderUserPager();
            return;
        }
        host.innerHTML = `
            <div class="user-admin-head">
                <span>账号</span><span>显示名</span><span>租户</span><span>角色</span><span>状态</span><span>更新时间</span><span>操作</span>
            </div>
            ${users.map(user => `
                <div class="user-admin-row">
                    <div class="ua-user"><b>${escapeHtml(user.username)}</b><small>#${user.id}</small></div>
                    <span>${escapeHtml(user.displayName || '—')}</span>
                    <span class="mono">${escapeHtml(user.tenantId)}</span>
                    <span class="role-chip ${user.role === 'ADMIN' ? 'admin' : ''}">${escapeHtml(user.role)}</span>
                    <span class="state-chip ${user.status === 1 ? 'on' : 'off'}">${user.status === 1 ? '启用' : '禁用'}</span>
                    <span class="mono">${formatTime(user.updateTime || user.createTime)}</span>
                    <div class="ua-actions">
                        <button class="link-btn" data-action="edit" data-id="${user.id}">编辑</button>
                        <button class="link-btn" data-action="password" data-id="${user.id}">重置密码</button>
                        <button class="link-btn ${user.status === 1 ? 'danger-text' : ''}" data-action="toggle" data-id="${user.id}">${user.status === 1 ? '禁用' : '启用'}</button>
                    </div>
                </div>`).join('')}`;
        renderUserPager();
    }

    function renderUserPager() {
        const { page, size, total } = state.users;
        const pages = Math.max(1, Math.ceil(total / size));
        $('#userPager').innerHTML = `
            <span>共 ${formatNumber(total)} 个账号 · 第 ${page} / ${pages} 页</span>
            <div class="pager-actions">
                <button class="btn ghost small" data-page="${page - 1}" ${page <= 1 ? 'disabled' : ''}>上一页</button>
                <button class="btn ghost small" data-page="${page + 1}" ${page >= pages ? 'disabled' : ''}>下一页</button>
            </div>`;
    }

    /* ---------------- 审计日志 ---------------- */
    const AUDIT_ACTION_LABEL = {
        LOGIN_SUCCESS: '登录成功', LOGIN_FAILED: '登录失败',
        CHAT_ASK: '问答提问', DOC_UPLOAD: '文档上传', DOC_DELETE: '文档删除',
        DOC_DEDUP: '文档去重', DOC_ACL_UPDATE: '文档权限变更', DOC_ACL_QUERY: '文档权限查询',
        ADMIN_STATS_QUERY: '统计查询', ADMIN_QUOTA_QUERY: '配额查询', ADMIN_QUOTA_UPDATE: '配额修改',
        USER_CREATE: '账号新建', USER_UPDATE: '账号修改', USER_RESET_PASSWORD: '重置密码',
        USER_STATUS_CHANGE: '账号启停', OPEN_API_CHAT: '开放接口问答',
        APP_CREATE: '应用新建', APP_UPDATE: '应用修改', APP_STATUS_CHANGE: '应用启停',
        APP_DELETE: '应用删除', APP_ROTATE_KEY: '密钥轮换',
        KB_CREATE: '知识库新建', KB_UPDATE: '知识库修改', KB_DELETE: '知识库删除',
        CHUNK_UPDATE: '切片修改', CHUNK_STATUS_CHANGE: '切片状态变更',
        ORDER_CREATE: '创建订单', ORDER_PAY: '订单支付', ORDER_SHIP: '订单发货',
        ORDER_COMPLETE: '订单完成', ORDER_CANCEL: '订单取消',
        AFTER_SALE_CREATE: '发起售后', AFTER_SALE_APPROVE: '售后同意', AFTER_SALE_REJECT: '售后驳回',
        APPROVAL_CREATE: '提交审批', APPROVAL_APPROVE: '审批通过', APPROVAL_REJECT: '审批驳回',
        PRODUCT_CREATE: '商品新建', PRODUCT_UPDATE: '商品修改', PRODUCT_STATUS_CHANGE: '商品上下架',
        RULE_CREATE: '规则新建', RULE_UPDATE: '规则修改', RULE_DELETE: '规则删除',
        CUSTOMER_CREATE: '客户新建', CUSTOMER_UPDATE: '客户修改'
    };

    function auditActionLabel(action) {
        return AUDIT_ACTION_LABEL[action] || action || '—';
    }

    function bindAudit() {
        const form = $('#auditFilter');
        if (!form) { return; }
        form.addEventListener('submit', event => {
            event.preventDefault();
            const audit = state.audit;
            audit.action = $('#auditAction').value;
            audit.userId = $('#auditUser').value.trim();
            audit.success = $('#auditSuccess').value;
            audit.from = $('#auditFrom').value;
            audit.to = $('#auditTo').value;
            audit.keyword = $('#auditKeyword').value.trim();
            audit.page = 1;
            loadAudit();
        });
        $('#auditReset').addEventListener('click', () => {
            $('#auditFilter').reset();
            const audit = state.audit;
            audit.page = 1;
            audit.action = '';
            audit.userId = '';
            audit.success = '';
            audit.from = '';
            audit.to = '';
            audit.keyword = '';
            loadAudit();
        });
        $('#auditPager').addEventListener('click', event => {
            const button = event.target.closest('[data-page]');
            if (!button || button.disabled) { return; }
            state.audit.page = Number(button.dataset.page);
            loadAudit();
        });
        $('#auditTable').addEventListener('click', event => {
            const button = event.target.closest('[data-audit-id]');
            if (!button) { return; }
            const record = state.audit.records.find(item => String(item.id) === button.dataset.auditId);
            if (record) { openAuditDetail(record); }
        });
    }

    async function loadAudit() {
        const audit = state.audit;
        const query = new URLSearchParams({ page: audit.page, size: audit.size });
        ['action', 'userId', 'success', 'from', 'to', 'keyword'].forEach(key => {
            if (audit[key] !== '' && audit[key] !== null && audit[key] !== undefined) {
                query.set(key, audit[key]);
            }
        });
        try {
            const [page, summary, actions] = await Promise.all([
                api('/api/audit/logs?' + query.toString()),
                api('/api/audit/summary'),
                api('/api/audit/actions')
            ]);
            audit.records = page.records || [];
            audit.total = page.total || 0;
            audit.actions = actions || [];
            renderAuditActions();
            renderAuditSummary(summary || {});
            renderAudit();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderAuditActions() {
        const select = $('#auditAction');
        if (!select) { return; }
        const current = state.audit.action;
        const countOf = item => Number(item.count || 0);
        select.innerHTML = '<option value="">全部动作</option>'
            + state.audit.actions.map(item => {
                const code = String(item.action || '');
                return `<option value="${escapeHtml(code)}">${escapeHtml(auditActionLabel(code))} · ${formatNumber(countOf(item))}</option>`;
            }).join('');
        select.value = current;
    }

    function renderAuditSummary(summary) {
        $('#aTotal').textContent = formatNumber(Number(summary.total || 0));
        $('#aToday').textContent = formatNumber(Number(summary.today || 0));
        $('#aFailed').textContent = formatNumber(Number(summary.failedToday || 0));
        $('#aActions').textContent = formatNumber(Number(summary.actionCount || 0));
        $('#auditUpdated').textContent = '更新于 ' + new Date().toLocaleTimeString('zh-CN', { hour12: false });
    }

    function renderAudit() {
        const host = $('#auditTable');
        const records = state.audit.records;
        $('#auditCount').textContent = formatNumber(state.audit.total);
        if (!records.length) {
            host.innerHTML = '<div class="empty-hint">没有匹配的审计记录，试着放宽时间或动作条件。</div>';
            renderAuditPager();
            return;
        }
        host.innerHTML = `
            <div class="audit-head">
                <span>时间</span><span>操作人</span><span>动作</span><span>对象</span><span>详情</span><span>IP</span><span>结果</span>
            </div>
            ${records.map(record => `
                <div class="audit-row">
                    <span class="mono">${escapeHtml(formatTime(record.createTime))}</span>
                    <span class="audit-user">${escapeHtml(record.userId || '—')}</span>
                    <span><b class="audit-action">${escapeHtml(auditActionLabel(record.action))}</b><small class="mono">${escapeHtml(record.action || '')}</small></span>
                    <span class="mono audit-target" title="${escapeHtml(record.target || '')}">${escapeHtml(record.target || '—')}</span>
                    <button class="link-btn audit-detail" data-audit-id="${record.id}" title="${escapeHtml(record.detail || '')}">${escapeHtml(record.detail || '—')}</button>
                    <span class="mono">${escapeHtml(record.ip || '—')}</span>
                    <span class="state-chip ${record.success === 1 ? 'on' : 'off'}">${record.success === 1 ? '成功' : '失败'}</span>
                </div>`).join('')}`;
        renderAuditPager();
    }

    function renderAuditPager() {
        const { page, size, total } = state.audit;
        const pages = Math.max(1, Math.ceil(total / size));
        $('#auditPager').innerHTML = `
            <span>共 ${formatNumber(total)} 条 · 第 ${page} / ${pages} 页</span>
            <div class="pager-actions">
                <button class="btn ghost small" data-page="${page - 1}" ${page <= 1 ? 'disabled' : ''}>上一页</button>
                <button class="btn ghost small" data-page="${page + 1}" ${page >= pages ? 'disabled' : ''}>下一页</button>
            </div>`;
    }

    function openAuditDetail(record) {
        $('#modalTitle').textContent = '审计详情 · ' + auditActionLabel(record.action);
        const rows = [
            ['时间', formatTime(record.createTime)],
            ['操作人', record.userId || '—'],
            ['租户', record.tenantId || '—'],
            ['动作', `${auditActionLabel(record.action)}（${record.action || '—'}）`],
            ['对象', record.target || '—'],
            ['结果', record.success === 1 ? '成功' : '失败'],
            ['IP', record.ip || '—'],
            ['请求号', record.requestId || '—'],
            ['详情', record.detail || '—']
        ];
        $('#modalBody').innerHTML = `
            <div class="audit-detail-list">
                ${rows.map(([label, value]) => `<div class="audit-detail-item"><span>${escapeHtml(label)}</span><b>${escapeHtml(String(value))}</b></div>`).join('')}
            </div>
            <div class="confirm-actions"><button class="btn ghost small" type="button" id="auditDetailClose">关闭</button></div>`;
        showModal();
        $('#auditDetailClose').addEventListener('click', closeModal);
    }

    function openUserForm(user) {        const editing = Boolean(user);
        $('#modalTitle').textContent = editing ? '编辑账号' : '新建账号';
        $('#modalBody').innerHTML = `
            <form class="form-stack" id="userForm">
                <label class="form-field"><span>账号</span>
                    <input id="ufUsername" value="${editing ? escapeHtml(user.username) : ''}" ${editing ? 'disabled' : ''} placeholder="登录账号，创建后不可修改" autocomplete="off">
                </label>
                <label class="form-field"><span>显示名</span>
                    <input id="ufDisplayName" value="${editing ? escapeHtml(user.displayName || '') : ''}" placeholder="可选，默认与账号一致">
                </label>
                ${editing ? '' : `<label class="form-field"><span>初始密码</span>
                    <input id="ufPassword" type="password" placeholder="至少 6 位" autocomplete="new-password">
                </label>`}
                <label class="form-field"><span>租户</span>
                    <input id="ufTenant" value="${editing ? escapeHtml(user.tenantId) : escapeHtml(state.tenant)}" placeholder="如 east">
                </label>
                <label class="form-field"><span>角色</span>
                    <select id="ufRole">
                        <option value="USER" ${!editing || user.role === 'USER' ? 'selected' : ''}>USER</option>
                        <option value="ADMIN" ${editing && user.role === 'ADMIN' ? 'selected' : ''}>ADMIN</option>
                    </select>
                </label>
                <div class="confirm-actions">
                    <button class="btn ghost small" type="button" id="ufCancel">取消</button>
                    <button class="btn primary small" type="submit">${editing ? '保存' : '创建'}</button>
                </div>
            </form>`;
        showModal();
        $('#ufCancel').addEventListener('click', closeModal);
        $('#userForm').addEventListener('submit', async event => {
            event.preventDefault();
            const payload = {
                displayName: $('#ufDisplayName').value.trim(),
                tenantId: $('#ufTenant').value.trim(),
                role: $('#ufRole').value
            };
            if (!payload.tenantId) {
                toast('租户不能为空', 'error');
                return;
            }
            try {
                if (editing) {
                    await api(`/api/admin/users/${user.id}`, { method: 'PUT', body: payload });
                } else {
                    const username = $('#ufUsername').value.trim();
                    const password = $('#ufPassword').value;
                    if (!username || password.length < 6) {
                        toast('请填写账号，密码至少 6 位', 'error');
                        return;
                    }
                    await api('/api/admin/users', {
                        method: 'POST',
                        body: Object.assign({ username, password }, payload)
                    });
                }
                closeModal();
                toast(editing ? '账号已更新' : '账号已创建');
                loadUsers();
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    function openPasswordForm(user) {
        $('#modalTitle').textContent = '重置密码';
        $('#modalBody').innerHTML = `
            <p class="confirm-text">为账号 <b>${escapeHtml(user.username)}</b> 设置新密码。</p>
            <form class="form-stack" id="passwordForm">
                <label class="form-field"><span>新密码</span>
                    <input id="pwdValue" type="password" placeholder="至少 6 位" autocomplete="new-password">
                </label>
                <label class="form-field"><span>确认密码</span>
                    <input id="pwdConfirm" type="password" placeholder="再次输入" autocomplete="new-password">
                </label>
                <div class="confirm-actions">
                    <button class="btn ghost small" type="button" id="pwdCancel">取消</button>
                    <button class="btn primary small" type="submit">确认重置</button>
                </div>
            </form>`;
        showModal();
        $('#pwdCancel').addEventListener('click', closeModal);
        $('#passwordForm').addEventListener('submit', async event => {
            event.preventDefault();
            const value = $('#pwdValue').value;
            if (value.length < 6) {
                toast('密码至少 6 位', 'error');
                return;
            }
            if (value !== $('#pwdConfirm').value) {
                toast('两次输入的密码不一致', 'error');
                return;
            }
            try {
                await api(`/api/admin/users/${user.id}/password`, { method: 'PUT', body: { password: value } });
                closeModal();
                toast('密码已重置');
            } catch (error) {
                toast(error.message, 'error');
            }
        });
    }

    async function toggleUserStatus(user) {
        const next = user.status === 1 ? 0 : 1;
        const verb = next === 1 ? '启用' : '禁用';
        const confirmed = await confirmDialog(verb + '账号', `确定要${verb}账号「${user.username}」吗？`);
        if (!confirmed) { return; }
        try {
            await api(`/api/admin/users/${user.id}/status`, { method: 'PUT', body: { status: next } });
            toast(`账号已${verb}`);
            loadUsers();
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    /* ---------------- 弹窗与提示 ---------------- */
    let modalResolver = null;

    function showModal() {
        $('#modalHost').classList.remove('hidden');
    }

    function closeModal() {
        $('#modalHost').classList.add('hidden');
        const resolver = modalResolver;
        modalResolver = null;
        if (resolver) resolver(false);
    }

    function confirmDialog(title, text) {
        return new Promise(resolve => {
            $('#modalTitle').textContent = title;
            $('#modalBody').innerHTML = `
                <p class="confirm-text">${escapeHtml(text)}</p>
                <div class="confirm-actions">
                    <button class="btn ghost small" data-confirm="no">取消</button>
                    <button class="btn primary small" data-confirm="yes">确认</button>
                </div>`;
            modalResolver = resolve;
            showModal();
            $$('#modalBody [data-confirm]').forEach(button => {
                button.addEventListener('click', () => {
                    const yes = button.dataset.confirm === 'yes';
                    modalResolver = null;
                    closeModal();
                    resolve(yes);
                });
            });
            const primary = $('#modalBody [data-confirm="yes"]');
            if (primary) primary.focus();
        });
    }

    function toast(message, type) {
        const node = document.createElement('div');
        node.className = 'toast' + (type ? ' ' + type : '');
        node.textContent = message;
        $('#toastHost').append(node);
        setTimeout(() => {
            node.style.opacity = '0';
            node.style.transform = 'translateX(18px)';
            node.style.transition = 'all .25s ease';
            setTimeout(() => node.remove(), 260);
        }, 3600);
    }

    /* ---------------- 工具函数 ---------------- */
    function autoGrow(textarea) {
        textarea.style.height = 'auto';
        textarea.style.height = Math.min(textarea.scrollHeight, 160) + 'px';
    }

    function escapeHtml(value) {
        return String(value == null ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    /* ---------------- 轻量 Markdown 渲染（只支持对话里常见的几类语法） ---------------- */
    function renderMarkdown(raw) {
        const text = String(raw == null ? '' : raw).replace(/\r\n?/g, '\n');
        const lines = text.split('\n');
        const html = [];
        let i = 0;

        const inline = (value) => escapeHtml(value)
            .replace(/`([^`]+)`/g, '<code>$1</code>')
            .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
            .replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')
            .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g,
                '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>');

        const isTableSeparator = (line) => /^\s*\|?[\s:|-]*-[\s:|-]*\|?\s*$/.test(line || '') && (line || '').includes('-');
        const cells = (line) => line.replace(/^\s*\|/, '').replace(/\|\s*$/, '').split('|').map(cell => cell.trim());

        while (i < lines.length) {
            const line = lines[i];

            if (/^\s*$/.test(line)) { i++; continue; }

            // 代码块
            if (/^\s*```/.test(line)) {
                const lang = line.trim().replace(/^```/, '').trim();
                const buf = [];
                i++;
                while (i < lines.length && !/^\s*```/.test(lines[i])) { buf.push(lines[i]); i++; }
                i++;
                html.push(`<pre class="md-code"${lang ? ' data-lang="' + escapeHtml(lang) + '"' : ''}><code>${escapeHtml(buf.join('\n'))}</code></pre>`);
                continue;
            }

            // 标题
            const heading = line.match(/^(#{1,6})\s+(.*)$/);
            if (heading) {
                const level = Math.min(heading[1].length + 1, 6);
                html.push(`<h${level} class="md-h">${inline(heading[2].trim())}</h${level}>`);
                i++;
                continue;
            }

            // 分隔线
            if (/^\s*([-*_])\1{2,}\s*$/.test(line)) {
                html.push('<hr class="md-hr">');
                i++;
                continue;
            }

            // 表格
            if (line.includes('|') && i + 1 < lines.length && isTableSeparator(lines[i + 1])) {
                const head = cells(line);
                i += 2;
                const rows = [];
                while (i < lines.length && lines[i].includes('|') && !/^\s*$/.test(lines[i])) {
                    rows.push(cells(lines[i]));
                    i++;
                }
                const headHtml = '<tr>' + head.map(cell => `<th>${inline(cell)}</th>`).join('') + '</tr>';
                const bodyHtml = rows.map(row => '<tr>' + head.map((_, idx) =>
                    `<td>${inline(row[idx] == null ? '' : row[idx])}</td>`).join('') + '</tr>').join('');
                html.push(`<div class="md-table-wrap"><table class="md-table"><thead>${headHtml}</thead><tbody>${bodyHtml}</tbody></table></div>`);
                continue;
            }

            // 引用
            if (/^\s*>\s?/.test(line)) {
                const buf = [];
                while (i < lines.length && /^\s*>\s?/.test(lines[i])) {
                    buf.push(lines[i].replace(/^\s*>\s?/, ''));
                    i++;
                }
                html.push(`<blockquote class="md-quote">${inline(buf.join(' '))}</blockquote>`);
                continue;
            }

            // 列表（支持一级嵌套）
            if (/^\s*([-*+]|\d+\.)\s+/.test(line)) {
                const ordered = /^\s*\d+\./.test(line);
                const items = [];
                while (i < lines.length && /^\s*([-*+]|\d+\.)\s+/.test(lines[i])) {
                    const indent = (lines[i].match(/^\s*/) || [''])[0].length;
                    const content = lines[i].replace(/^\s*([-*+]|\d+\.)\s+/, '');
                    if (indent >= 2 && items.length) {
                        items[items.length - 1].sub.push(`<li>${inline(content)}</li>`);
                    } else {
                        items.push({ html: inline(content), sub: [] });
                    }
                    i++;
                }
                const inner = items.map(item => `<li>${item.html}`
                    + (item.sub.length ? `<ul class="md-list md-list-sub">${item.sub.join('')}</ul>` : '')
                    + '</li>').join('');
                html.push(ordered ? `<ol class="md-list">${inner}</ol>` : `<ul class="md-list">${inner}</ul>`);
                continue;
            }

            // 段落
            const para = [];
            while (i < lines.length && !/^\s*$/.test(lines[i])
                && !/^(#{1,6})\s+/.test(lines[i]) && !/^\s*```/.test(lines[i])
                && !/^\s*>\s?/.test(lines[i]) && !/^\s*([-*+]|\d+\.)\s+/.test(lines[i])
                && !(lines[i].includes('|') && i + 1 < lines.length && isTableSeparator(lines[i + 1]))) {
                para.push(lines[i]);
                i++;
            }
            if (para.length) {
                html.push(`<p class="md-p">${inline(para.join('\n')).replace(/\n/g, '<br>')}</p>`);
            } else {
                i++;
            }
        }
        return html.join('');
    }

    function formatNumber(value) {
        const number = Number(value || 0);
        return number.toLocaleString('zh-CN');
    }

    function formatCost(value) {
        const number = Number(value || 0);
        return '¥ ' + number.toFixed(4);
    }

    function formatSize(bytes) {
        if (!bytes) { return '0 B'; }
        if (bytes < 1024) { return bytes + ' B'; }
        if (bytes < 1024 * 1024) { return (bytes / 1024).toFixed(1) + ' KB'; }
        return (bytes / 1024 / 1024).toFixed(1) + ' MB';
    }

    function formatTime(value) {
        if (!value) { return '—'; }
        return String(value).replace('T', ' ').slice(0, 16);
    }

    init();
})();
