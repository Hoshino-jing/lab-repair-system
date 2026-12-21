/* ===== 公共 JS：axios 封装 / 登录守卫 / 顶栏组件 / 工单详情组件 / 通知轮询 ===== */

// axios 实例
const http = axios.create({ timeout: 20000 });

// 响应拦截：401 跳登录页
http.interceptors.response.use(
    r => r,
    err => {
        const st = err.response && err.response.status;
        if (st === 401 && location.pathname.indexOf('login.html') < 0) {
            location.href = '/login.html';
        }
        return Promise.reject(err);
    }
);

// 统一请求：code!=0 时弹出错误信息并抛异常
async function reqGet(url, params) {
    return unwrapRes((await http.get(url, { params })).data);
}
async function reqPost(url, data) {
    return unwrapRes((await http.post(url, data)).data);
}
async function reqPut(url, data) {
    return unwrapRes((await http.put(url, data)).data);
}
async function reqDelete(url) {
    return unwrapRes((await http.delete(url)).data);
}
function unwrapRes(body) {
    if (!body || body.code !== 0) {
        const msg = body && body.msg ? body.msg : '请求失败';
        ElementPlus.ElMessage.error(msg);
        throw new Error(msg);
    }
    return body.data;
}

// 状态显示映射
const STATUS_MAP = {
    PENDING_DISPATCH: { label: '待分派', tag: 'warning' },
    CLAIMED: { label: '已接单', tag: 'primary' },
    WAITING_ACCEPT: { label: '待验收', tag: 'info' },
    REJECTED: { label: '已驳回', tag: 'danger' },
    COMPLETED: { label: '已完成', tag: 'success' },
    CANCELLED: { label: '已取消', tag: 'info' }
};
const ACCEPT_MAP = { NONE: '未验收', PASSED: '验收通过', FAILED: '验收不通过' };
const ROLE_HOME = { ADMIN: '/admin.html', ENGINEER: '/engineer.html', REPORTER: '/index.html' };

function statusLabel(s) { return STATUS_MAP[s] ? STATUS_MAP[s].label : s || '-'; }
function statusTag(s) { return STATUS_MAP[s] ? STATUS_MAP[s].tag : 'info'; }
function fmt(t) { return t || '-'; }
function photoList(s) { return s ? String(s).split(',').filter(x => x) : []; }

// 当前登录用户
let ME = null;
async function loadMe(expectedRole) {
    ME = await reqGet('/api/me');
    if (expectedRole && ME.role !== expectedRole) {
        location.href = ROLE_HOME[ME.role] || '/login.html';
        throw new Error('无权访问该页面');
    }
    return ME;
}

// 通知数据（响应式，顶栏组件直接引用）
const bell = Vue.reactive({ unread: 0, list: [] });
async function refreshBell() {
    try {
        const data = await reqGet('/api/notifications', { page: 1, size: 20 });
        bell.unread = data.unread;
        bell.list = data.records || [];
    } catch (e) { /* 忽略 */ }
}
async function markAllRead() {
    await reqPost('/api/notifications/read-all');
    refreshBell();
    ElementPlus.ElMessage.success('已全部标记为已读');
}

// 顶栏组件
const PageHeader = {
    data() {
        return {
            me: ME, bell, visible: false,
            // 全局搜索
            searchQ: '', searchOpen: false, searching: false,
            searchRes: { orders: [], devices: [], users: [] },
            // 搜索结果详情
            detailVisible: false, detailId: null,
            deviceDetailVisible: false, deviceDetail: null,
            userDetailVisible: false, userDetail: null
        };
    },
    computed: {
        roleText() {
            return { ADMIN: '管理员', ENGINEER: '维修工程师', REPORTER: '报修人员' }[this.me.role] || this.me.role;
        },
        roleLabel() {
            return { ADMIN: '管理后台', ENGINEER: '工程师工作台', REPORTER: '报修服务' }[this.me.role] || '';
        },
        searchKw() {
            return (this.searchQ || '').trim();
        },
        searchEmpty() {
            return !this.searchRes.orders.length && !this.searchRes.devices.length && !this.searchRes.users.length;
        }
    },
    mounted() {
        this._onDocClick = (e) => {
            if (this.searchOpen && this.$refs.searchWrap && !this.$refs.searchWrap.contains(e.target)) {
                this.searchOpen = false;
            }
        };
        document.addEventListener('click', this._onDocClick);
    },
    beforeUnmount() {
        document.removeEventListener('click', this._onDocClick);
    },
    methods: {
        async markAll() { await markAllRead(); },
        async logout() {
            try { await http.post('/logout'); } catch (e) { /* 忽略 */ }
            location.href = '/login.html';
        },
        fmtTime: fmt,
        statusLabel, statusTag, markKeyword,
        roleName(r) { return { ADMIN: '管理员', ENGINEER: '维修工程师', REPORTER: '报修人员' }[r] || r; },
        // ===== 全局搜索 =====
        onSearchFocus() {
            if (this.searchKw) this.searchOpen = true;
        },
        onSearchInput() {
            clearTimeout(this._st);
            if (!this.searchKw) {
                this.searchOpen = false;
                this.searchRes = { orders: [], devices: [], users: [] };
                return;
            }
            this.searchOpen = true;
            this._st = setTimeout(() => this.doSearch(), 260);
        },
        async doSearch() {
            const kw = this.searchKw;
            if (!kw) { this.searchOpen = false; return; }
            this.searchOpen = true;
            this.searching = true;
            try {
                const r = await reqGet('/api/search', { keyword: kw });
                this.searchRes = {
                    orders: r.orders || [],
                    devices: r.devices || [],
                    users: r.users || []
                };
            } catch (e) {
                this.searchRes = { orders: [], devices: [], users: [] };
            } finally {
                this.searching = false;
            }
        },
        openSearchOrder(o) {
            this.searchOpen = false;
            this.detailId = o.id;
            this.detailVisible = true;
        },
        openSearchDevice(d) {
            this.searchOpen = false;
            this.deviceDetail = d;
            this.deviceDetailVisible = true;
        },
        openSearchUser(u) {
            this.searchOpen = false;
            this.userDetail = u;
            this.userDetailVisible = true;
        }
    },
    template: `
    <div class="page-header">
        <div class="logo">
            <span class="logo-mark">⚗</span>
            实验室设备报修工单系统 <span class="accent">| {{ roleLabel }}</span>
        </div>
        <div class="spacer"></div>
        <div class="header-search" ref="searchWrap">
            <el-input v-model="searchQ" placeholder="全局搜索：工单号 / 设备 / 报修人" clearable
                      class="search-input" @input="onSearchInput" @focus="onSearchFocus"
                      @keyup.enter="doSearch">
                <template #prefix><span style="opacity:.75">🔎</span></template>
            </el-input>
            <div class="search-panel" v-if="searchOpen">
                <div v-if="searching" class="search-hint">正在检索「{{ searchKw }}」...</div>
                <template v-else-if="searchKw">
                    <div v-if="searchEmpty" class="search-hint">未找到与「{{ searchKw }}」相关的内容</div>
                    <template v-else>
                        <div v-if="searchRes.orders.length" class="search-group">
                            <div class="search-group-title">工单 <span>{{ searchRes.orders.length }}</span></div>
                            <div v-for="o in searchRes.orders" :key="'o' + o.id" class="search-item" @click="openSearchOrder(o)">
                                <div class="si-main" v-html="markKeyword(o.orderNo + ' · ' + o.deviceName, searchKw)"></div>
                                <div class="si-sub">
                                    <span>报修人 {{ o.reporterName }}</span>
                                    <span>· {{ o.engineerName || '未分派' }}</span>
                                    <el-tag size="small" :type="statusTag(o.status)" effect="plain">{{ statusLabel(o.status) }}</el-tag>
                                </div>
                            </div>
                        </div>
                        <div v-if="searchRes.devices.length" class="search-group">
                            <div class="search-group-title">设备 <span>{{ searchRes.devices.length }}</span></div>
                            <div v-for="d in searchRes.devices" :key="'d' + d.id" class="search-item" @click="openSearchDevice(d)">
                                <div class="si-main" v-html="markKeyword(d.deviceCode + ' · ' + d.deviceName, searchKw)"></div>
                                <div class="si-sub">
                                    <span>{{ d.category || '-' }}</span><span>· {{ d.location || '-' }}</span>
                                    <el-tag size="small" :type="d.status === 'NORMAL' ? 'success' : 'danger'" effect="plain">
                                        {{ d.status === 'NORMAL' ? '正常' : '报废' }}
                                    </el-tag>
                                </div>
                            </div>
                        </div>
                        <div v-if="searchRes.users.length" class="search-group">
                            <div class="search-group-title">报修人 / 人员 <span>{{ searchRes.users.length }}</span></div>
                            <div v-for="u in searchRes.users" :key="'u' + u.id" class="search-item" @click="openSearchUser(u)">
                                <div class="si-main" v-html="markKeyword(u.realName + '（' + u.username + '）', searchKw)"></div>
                                <div class="si-sub">
                                    <span>{{ roleName(u.role) }}</span><span>· {{ u.phone || '无联系电话' }}</span>
                                </div>
                            </div>
                        </div>
                    </template>
                </template>
                <div v-else class="search-hint">输入工单号、设备编号、设备名称或报修人，回车一键检索</div>
            </div>
        </div>
        <el-popover v-model:visible="visible" width="380" trigger="click">
            <template #reference>
                <div class="header-chip" style="cursor:pointer">
                    <el-badge :value="bell.unread" :hidden="bell.unread === 0">
                        <span style="font-size:16px">🔔</span>
                    </el-badge>
                    <span class="txt">通知</span>
                </div>
            </template>
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px">
                <b style="font-size:14px;color:var(--text-1)">📬 消息通知</b>
                <el-link type="primary" :underline="false" @click="markAll" v-if="bell.unread > 0">全部已读</el-link>
            </div>
            <el-empty v-if="bell.list.length === 0" description="暂无通知" :image-size="60"/>
            <div v-else style="max-height:320px;overflow:auto">
                <div v-for="n in bell.list" :key="n.id" style="padding:9px 4px;border-bottom:1px solid var(--line)">
                    <div style="font-size:13px;font-weight:600;color:var(--text-1)">
                        <el-badge is-dot v-if="!n.readFlag" style="margin-right:4px"/>{{ n.title }}
                    </div>
                    <div style="font-size:12px;color:var(--text-2);margin-top:3px">{{ n.content }}</div>
                    <div class="log-line" style="margin-top:3px">{{ fmtTime(n.createTime) }}</div>
                </div>
            </div>
        </el-popover>
        <div class="header-chip">
            <span class="header-avatar">{{ me.realName ? me.realName.charAt(0) : 'U' }}</span>
            <span class="txt">{{ me.realName }} · {{ roleText }}</span>
        </div>
        <div class="header-chip logout link" @click="logout" title="退出登录">
            <span style="font-size:15px">🚪</span><span class="txt">退出</span>
        </div>

        <!-- 搜索结果：工单详情 -->
        <order-detail-dialog v-model="detailVisible" :order-id="detailId"></order-detail-dialog>

        <!-- 搜索结果：设备详情 -->
        <el-dialog v-model="deviceDetailVisible" title="设备台账详情" width="560px">
            <el-descriptions v-if="deviceDetail" :column="2" border size="small">
                <el-descriptions-item label="设备编号">{{ deviceDetail.deviceCode }}</el-descriptions-item>
                <el-descriptions-item label="设备名称">{{ deviceDetail.deviceName }}</el-descriptions-item>
                <el-descriptions-item label="设备分类">{{ deviceDetail.category || '-' }}</el-descriptions-item>
                <el-descriptions-item label="实验室位置">{{ deviceDetail.location || '-' }}</el-descriptions-item>
                <el-descriptions-item label="归属单位">{{ deviceDetail.ownerDept || '-' }}</el-descriptions-item>
                <el-descriptions-item label="设备状态">
                    <el-tag size="small" :type="deviceDetail.status === 'NORMAL' ? 'success' : 'danger'">
                        {{ deviceDetail.status === 'NORMAL' ? '正常' : '已报废' }}
                    </el-tag>
                </el-descriptions-item>
                <el-descriptions-item label="购置信息" :span="2">{{ deviceDetail.purchaseInfo || '-' }}</el-descriptions-item>
                <el-descriptions-item label="维保周期">{{ deviceDetail.maintenanceCycleMonths ? deviceDetail.maintenanceCycleMonths + ' 个月' : '-' }}</el-descriptions-item>
                <el-descriptions-item label="上次维保">{{ deviceDetail.lastMaintenanceDate || '-' }}</el-descriptions-item>
            </el-descriptions>
            <template #footer>
                <el-button @click="deviceDetailVisible = false">关闭</el-button>
            </template>
        </el-dialog>

        <!-- 搜索结果：人员详情 -->
        <el-dialog v-model="userDetailVisible" title="人员信息" width="480px">
            <el-descriptions v-if="userDetail" :column="1" border size="small">
                <el-descriptions-item label="登录账号">{{ userDetail.username }}</el-descriptions-item>
                <el-descriptions-item label="姓名">{{ userDetail.realName }}</el-descriptions-item>
                <el-descriptions-item label="角色">{{ roleName(userDetail.role) }}</el-descriptions-item>
                <el-descriptions-item label="联系电话">{{ userDetail.phone || '-' }}</el-descriptions-item>
                <el-descriptions-item label="账号状态">
                    <el-tag size="small" :type="userDetail.enabled ? 'success' : 'info'">{{ userDetail.enabled ? '启用' : '停用' }}</el-tag>
                </el-descriptions-item>
                <el-descriptions-item label="负责分类" v-if="userDetail.role === 'ENGINEER'">{{ userDetail.responsibleCategories || '-' }}</el-descriptions-item>
                <el-descriptions-item label="负责区域" v-if="userDetail.role === 'ENGINEER'">{{ userDetail.responsibleArea || '-' }}</el-descriptions-item>
            </el-descriptions>
            <template #footer>
                <el-button @click="userDetailVisible = false">关闭</el-button>
            </template>
        </el-dialog>
    </div>`
};

// 关键词高亮（先做 HTML 转义，再包裹高亮标签）
function escapeHtml(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g,
        c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}
function markKeyword(text, kw) {
    const safe = escapeHtml(text);
    const k = escapeHtml((kw || '').trim());
    if (!k) return safe;
    const re = new RegExp(k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'ig');
    return safe.replace(re, m => '<span class="search-hl">' + m + '</span>');
}

// 工单详情弹窗组件（含维修记录 + 操作日志时间线）
const OrderDetailDialog = {
    props: ['orderId', 'modelValue'],
    emits: ['update:modelValue'],
    data() {
        return { order: null, logs: [], records: [], acceptMap: ACCEPT_MAP };
    },
    watch: {
        modelValue(v) {
            if (v && this.orderId) {
                this.load();
            }
        }
    },
    methods: {
        async load() {
            const d = await reqGet('/api/orders/' + this.orderId);
            this.order = d.order;
            this.logs = d.logs;
            this.records = d.records;
        },
        fmt, statusLabel, statusTag, photoList,
        priorityTag(p) {
            return { P0: 'danger', P1: 'warning', P2: 'primary', P3: 'info' }[p] || 'info';
        },
        priorityName(p) {
            return { P0: '紧急', P1: '高', P2: '中', P3: '低' }[p] || '';
        }
    },
    template: `
    <el-dialog :model-value="modelValue" @update:model-value="v => $emit('update:modelValue', v)"
               title="工单详情" width="740px" top="6vh">
        <template v-if="order">
            <el-descriptions :column="2" border size="small">
                <el-descriptions-item label="工单编号">{{ order.orderNo }}</el-descriptions-item>
                <el-descriptions-item label="故障等级">
                    <el-tag v-if="order.priority" :type="priorityTag(order.priority)" size="small" effect="dark">
                        {{ order.priority }} {{ priorityName(order.priority) }}
                    </el-tag>
                    <span v-else>-</span>
                </el-descriptions-item>
                <el-descriptions-item label="当前状态">
                    <el-tag :type="statusTag(order.status)" size="small">{{ statusLabel(order.status) }}</el-tag>
                    <span v-if="order.overdue" class="overdue-tag">已超时</span>
                </el-descriptions-item>
                <el-descriptions-item label="设备编号">{{ order.deviceCode }}</el-descriptions-item>
                <el-descriptions-item label="设备名称">{{ order.deviceName }}</el-descriptions-item>
                <el-descriptions-item label="设备分类">{{ order.category || '-' }}</el-descriptions-item>
                <el-descriptions-item label="实验室位置">{{ order.location || '-' }}</el-descriptions-item>
                <el-descriptions-item label="报修人">{{ order.reporterName }}</el-descriptions-item>
                <el-descriptions-item label="联系方式">{{ order.contact }}</el-descriptions-item>
                <el-descriptions-item label="提交时间">{{ fmt(order.createTime) }}</el-descriptions-item>
                <el-descriptions-item label="完成时间">{{ fmt(order.finishTime) }}</el-descriptions-item>
                <el-descriptions-item label="维修工程师">{{ order.engineerName || '-' }}</el-descriptions-item>
                <el-descriptions-item label="验收状态">{{ acceptMap[order.acceptStatus] || order.acceptStatus }}</el-descriptions-item>
                <el-descriptions-item label="服务评价" :span="2" v-if="order.rating">
                    <div class="detail-rating">
                        <span class="dr-stars">★ {{ order.rating }}.0</span>
                        <span class="dr-comment">{{ order.ratingComment || '（未填写评语）' }}</span>
                    </div>
                </el-descriptions-item>
                <el-descriptions-item label="故障现象" :span="2">{{ order.faultDesc }}</el-descriptions-item>
                <el-descriptions-item label="AI 判断依据" :span="2" v-if="order.aiReason">
                    <div style="background:rgba(91,124,250,.1);border:1px solid rgba(91,124,250,.25);padding:10px 12px;border-radius:8px;font-size:13px;color:var(--text-2);line-height:1.7">
                        <div style="font-weight:600;color:var(--neon-blue);margin-bottom:5px">🤖 AI 分析依据</div>
                        {{ order.aiReason }}
                    </div>
                </el-descriptions-item>
                <el-descriptions-item label="AI 维修建议" :span="2" v-if="order.aiSuggestion">
                    <div style="background:rgba(52,211,153,.08);border:1px solid rgba(52,211,153,.22);padding:10px 12px;border-radius:8px;font-size:13px;color:var(--text-2);line-height:1.7">
                        <div style="font-weight:600;color:var(--ok);margin-bottom:5px">💡 AI 维修建议</div>
                        {{ order.aiSuggestion }}
                    </div>
                </el-descriptions-item>
                <el-descriptions-item label="故障照片" :span="2">
                    <div class="photo-list">
                        <el-image v-for="(p,i) in photoList(order.faultPhotos)" :key="i" :src="p"
                                  :preview-src-list="photoList(order.faultPhotos)" fit="cover"/>
                    </div>
                    <span v-if="photoList(order.faultPhotos).length === 0" class="log-line">未上传</span>
                </el-descriptions-item>
                <el-descriptions-item v-if="order.rejectReason" label="驳回原因" :span="2">{{ order.rejectReason }}</el-descriptions-item>
                <el-descriptions-item v-if="order.acceptFailReason" label="验收异议" :span="2">{{ order.acceptFailReason }}</el-descriptions-item>
                <el-descriptions-item v-if="order.cancelReason" label="取消原因" :span="2">{{ order.cancelReason }}</el-descriptions-item>
            </el-descriptions>

            <div class="detail-title">维修记录（{{ records.length }} 轮）</div>
            <el-empty v-if="records.length === 0" description="暂无维修记录" :image-size="50"/>
            <div v-for="r in records" :key="r.id"
                 style="border:1px solid var(--line);border-radius:8px;padding:12px;margin-bottom:8px;background:rgba(91,124,250,.05)">
                <div style="font-size:13px;font-weight:600;color:var(--neon-blue)">
                    第 {{ r.repairRound }} 轮 · {{ r.engineerName }} · {{ fmt(r.repairTime) }}
                </div>
                <div style="font-size:13px;margin-top:4px">故障根因：{{ r.rootCause }}</div>
                <div style="font-size:13px;margin-top:2px">维修方案：{{ r.solution }}</div>
                <div style="font-size:13px;margin-top:2px" v-if="r.parts">更换配件：{{ r.parts }}</div>
                <div style="font-size:13px;margin-top:2px" v-if="r.cost != null">维修费用：￥{{ r.cost }}</div>
                <div class="photo-list" style="margin-top:6px" v-if="photoList(r.photos).length">
                    <el-image v-for="(p,j) in photoList(r.photos)" :key="j" :src="p"
                              :preview-src-list="photoList(r.photos)" fit="cover"/>
                </div>
            </div>

            <div class="detail-title">操作日志（状态变更全流程）</div>
            <el-timeline>
                <el-timeline-item v-for="l in logs" :key="l.id" :timestamp="fmt(l.createTime)" placement="top">
                    <b>{{ l.operatorName }}</b> · {{ l.detail }}
                    <span class="log-line" v-if="l.fromStatus">（{{ statusLabel(l.fromStatus) }} → {{ statusLabel(l.toStatus) }}）</span>
                </el-timeline-item>
            </el-timeline>
        </template>
    </el-dialog>`
};

// 页面启动：登录守卫 + 挂载 + 通知轮询
async function startApp(role, RootComponent) {
    await loadMe(role);
    const app = Vue.createApp(RootComponent);
    app.use(ElementPlus, { locale: ElementPlusLocaleZhCn });
    app.component('page-header', PageHeader);
    app.component('order-detail-dialog', OrderDetailDialog);
    app.mount('#app');
    refreshBell();
    setInterval(refreshBell, 15000);
}
