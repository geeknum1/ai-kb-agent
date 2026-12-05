(() => {
    'use strict';

    const $ = (selector, root = document) => root.querySelector(selector);
    const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

    const PAGE_META = {
        overview: { eyebrow: 'WORKSPACE', title: '运营概览' },
        knowledge: { eyebrow: 'KNOWLEDGE BASE', title: '知识库' },
        apps: { eyebrow: 'APPLICATION', title: '应用管理' },
        hittest: { eyebrow: 'RETRIEVAL DEBUG', title: '命中测试' },
        rag: { eyebrow: 'RETRIEVAL AUGMENTED', title: '知识问答' },
        agent: { eyebrow: 'TOOL ORCHESTRATION', title: '业务 Agent' },
        stats: { eyebrow: 'GOVERNANCE', title: '运营统计' },
        users: { eyebrow: 'ACCESS CONTROL', title: '账号管理' }
    };

    const STATUS_MAP = {
        READY: { cls: 'ready', label: 'READY' },
        PENDING: { cls: 'pending', label: 'PENDING' },
        PARSING: { cls: 'parsing', label: 'PARSING' },
        FAILED: { cls: 'failed', label: 'FAILED' }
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
        ragSession: sessionId(),
        agentSession: sessionId(),
        uploadQueue: [],
        uploading: false,
        polling: null,
        kbs: [],
        currentKbId: null,
        apps: [],
        users: { page: 1, size: 10, keyword: '', tenantId: '', role: '', status: '', records: [], total: 0 },
        chatting: { rag: false, agent: false }
    };

    let uiBound = false;
    let healthTimer = null;

    /* ---------------- 初始化 ---------------- */
    function init() {
        bindLogin();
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
        state.ragSession = sessionId();
        state.agentSession = sessionId();
        $('#loginGate').classList.add('hidden');
        renderContext();
        renderAccount();
        $('#navUsers').classList.toggle('hidden', user.role !== 'ADMIN');
        ['#appCreateBtn', '#kbCreateBtn'].forEach(selector => {
            const element = $(selector);
            if (element) { element.classList.toggle('hidden', user.role !== 'ADMIN'); }
        });
        $('#ragSession').textContent = 'SESSION ' + shortId(state.ragSession);
        $('#agentSession').textContent = 'SESSION ' + shortId(state.agentSession);
        if (!uiBound) {
            bindNavigation();
            bindCommon();
            bindKnowledge();
            bindApps();
            bindHitTest();
            bindChat('rag');
            bindChat('agent');
            bindStats();
            bindUsers();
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

    function sessionId() {
        return (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random())
            .replace(/-/g, '').slice(0, 16);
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
                loadDocs();
                loadStats();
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
            case 'rag':
            case 'agent':
                loadChatApps();
                break;
            case 'stats':
                loadStats();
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

        dropzone.addEventListener('click', () => input.click());
        dropzone.addEventListener('keydown', event => {
            if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault();
                input.click();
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
        ['ragApp', 'agentApp'].forEach(id => {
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
    }

    async function loadDocs(spin) {
        try {
            const scoped = state.page === 'knowledge' && state.currentKbId != null;
            const docs = await api(scoped ? `/api/doc/list?kbId=${state.currentKbId}` : '/api/doc/list');
            state.docs = docs || [];
            renderDocs();
            renderOverviewDocs();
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
                <div class="form-actions">
                    ${app ? `<button class="btn ghost small history-btn" type="button" data-history>版本历史（v${data.version}）</button>
                    <button class="btn ghost small" type="button" data-rotate>轮换 API Key</button>` : ''}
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

    /* ---------------- 对话 ---------------- */
    function bindChat(kind) {
        const form = $(`#${kind}Form`);
        const input = $(`#${kind}Input`);
        if (!form) { return; }

        form.addEventListener('submit', event => {
            event.preventDefault();
            sendMessage(kind);
        });
        input.addEventListener('keydown', event => {
            if (event.key === 'Enter' && !event.shiftKey) {
                event.preventDefault();
                sendMessage(kind);
            }
        });
        input.addEventListener('input', () => autoGrow(input));
        $$(`#${kind}Prompts button`).forEach(button => {
            button.addEventListener('click', () => {
                input.value = button.dataset.prompt || '';
                autoGrow(input);
                sendMessage(kind);
            });
        });
    }

    async function sendMessage(kind) {
        if (state.chatting[kind]) { return; }
        const input = $(`#${kind}Input`);
        const question = input.value.trim();
        if (!question) { return; }

        state.chatting[kind] = true;
        const sendBtn = $(`#${kind}Form .send-btn`);
        sendBtn.disabled = true;
        input.value = '';
        autoGrow(input);

        const host = $(`#${kind}Messages`);
        clearEmptyState(host);
        appendUserMessage(host, question);
        const typing = appendTyping(host);

        const endpoint = kind === 'rag' ? '/api/chat/ask/stream' : '/api/agent/chat/stream';
        const appSelect = $(`#${kind}App`);
        const appId = appSelect && appSelect.value ? Number(appSelect.value) : null;
        const payload = kind === 'rag'
            ? {
                sessionId: state.ragSession,
                question,
                appId
            }
            : {
                sessionId: state.agentSession,
                message: question,
                appId
            };

        let shell = null;
        let serverError = null;
        try {
            await consumeSse(endpoint, payload, (event, data) => {
                if (event === 'meta') {
                    typing.remove();
                    if (!shell) { shell = createAssistantShell(host, data, kind); }
                } else if (event === 'delta') {
                    if (!shell) {
                        typing.remove();
                        shell = createAssistantShell(host, {}, kind);
                    }
                    shell.bubble.textContent += (data.text || '');
                    host.scrollTop = host.scrollHeight;
                } else if (event === 'done') {
                    if (!shell) {
                        typing.remove();
                        shell = createAssistantShell(host, {}, kind);
                    }
                    if (kind === 'agent' && Array.isArray(data.toolCalls)
                        && data.toolCalls.length && !shell.toolsRendered) {
                        shell.body.insertBefore(renderToolStrip(data.toolCalls), shell.bubble);
                        shell.toolsRendered = true;
                    }
                    updateAssistantMeta(shell, data);
                } else if (event === 'error') {
                    serverError = data.message || '请求失败';
                }
            });
        } catch (streamFailure) {
            // 浏览器不支持流式或网络中断时，回退到普通接口
            try {
                const fallbackPath = endpoint.replace(/\/stream$/, '');
                const data = await api(fallbackPath, { method: 'POST', body: payload });
                if (shell) { shell.wrapper.remove(); }
                appendAssistantMessage(host, data, kind);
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
            state.chatting[kind] = false;
            sendBtn.disabled = false;
            input.focus();
            host.scrollTop = host.scrollHeight;
        }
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

    function createAssistantShell(host, data, kind) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant' + (data.degraded ? ' error' : '');
        wrapper.innerHTML = '<div class="avatar">AI</div>';

        const body = document.createElement('div');
        body.className = 'msg-body';

        if (kind === 'agent' && Array.isArray(data.toolCalls) && data.toolCalls.length) {
            body.append(renderToolStrip(data.toolCalls));
        }

        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        body.append(bubble);

        if (kind === 'rag' && Array.isArray(data.sources) && data.sources.length) {
            body.append(renderSources(data.sources));
        }

        const meta = document.createElement('div');
        meta.className = 'msg-meta';
        body.append(meta);

        wrapper.append(body);
        host.append(wrapper);
        host.scrollTop = host.scrollHeight;
        return { wrapper, bubble, meta, body };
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
                <div class="source-snippet">${escapeHtml(source.snippet || '')}</div>`;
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

    function appendAssistantMessage(host, data, kind) {
        const wrapper = document.createElement('div');
        wrapper.className = 'msg assistant' + (data.degraded ? ' error' : '');
        wrapper.innerHTML = '<div class="avatar">AI</div>';

        const body = document.createElement('div');
        body.className = 'msg-body';

        if (kind === 'agent' && Array.isArray(data.toolCalls) && data.toolCalls.length) {
            body.append(renderToolStrip(data.toolCalls));
        }

        const bubble = document.createElement('div');
        bubble.className = 'bubble';
        bubble.textContent = data.answer || '';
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
            renderStats(stats);
            renderOverviewKpis();
        } catch (error) {
            if (state.page === 'stats') {
                toast(error.message, 'error');
            }
        }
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
        $('#sceneBars').innerHTML = entries.length
            ? entries.map(([scene, count]) => `
                <div class="scene-row">
                    <span>${escapeHtml(String(scene).toUpperCase())}</span>
                    <div class="scene-track">
                        <div class="scene-fill ${scene === 'agent' ? 'gold' : ''}" style="width:${Math.max(6, Math.round(count / max * 100))}%"></div>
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
        $('#kpiDocs').textContent = formatNumber(docs.length);
        $('#kpiChunks').textContent = formatNumber(chunks);
        if (state.stats) {
            $('#kpiCalls').textContent = formatNumber(state.stats.calls);
            $('#kpiTokens').textContent = formatNumber(state.stats.totalTokens);
            $('#kpiCost').textContent = '成本估算 ' + formatCost(state.stats.cost);
        }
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

    function openUserForm(user) {
        const editing = Boolean(user);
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
    function showModal() {
        $('#modalHost').classList.remove('hidden');
    }

    function closeModal() {
        $('#modalHost').classList.add('hidden');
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
            showModal();
            $$('#modalBody [data-confirm]').forEach(button => {
                button.addEventListener('click', () => {
                    closeModal();
                    resolve(button.dataset.confirm === 'yes');
                });
            });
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
