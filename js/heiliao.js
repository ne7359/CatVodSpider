/*
@header({
  searchable: 2,
  filterable: 0,
  quickSearch: 1,
  title: '黑料不打烊',
  '类型': '影视',
  lang: 'ds'
})
*/

// 黑料不打烊 drpy 规则（TVBox-Win 用，安卓 TV 的 drpy 引擎也可加载）
// 与安卓版 csp_HeiLiao 同源：分类 .slider-content，列表 .video-item，
// 分页必须带尾斜杠（/page/1/），搜索走 POST /index/search_article，
// 详情从 .dplayer 的 config 取直链，封面图 AES 加密走 proxy_rule 解密。
// 域名轮换时改下面 rule.host 即可。

function hlClean(s) {
    return String(s || '').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&')
        .replace(/[$#]/g, ' ').trim();
}

function hlAbs(url) {
    url = String(url || '').trim();
    if (!url) return '';
    if (url.indexOf('http') === 0) return url;
    if (url.indexOf('//') === 0) return 'https:' + url;
    return rule.host + (url.indexOf('/') === 0 ? url : '/' + url);
}

async function hlFetch(url, options) {
    options = options || {};
    options.headers = rule.headers;
    return await request(url, options);
}

function hlPic(pic, ctx) {
    if (!pic) return '';
    pic = hlAbs(pic);
    // 封面是 AES 加密的 base64 文本，必须经 proxy_rule 解密才能显示；
    // 引擎不支持 getProxyUrl 时退回原地址（图片可能不显示，不影响播放）。
    try {
        if (ctx && typeof ctx.getProxyUrl === 'function') {
            return ctx.getProxyUrl() + '&url=' + encodeURIComponent(pic);
        }
    } catch (e) {}
    return pic;
}

var rule = {
    类型: '影视',
    title: '黑料不打烊',
    desc: 'laowd.bywictrj.cc',
    host: 'https://laowd.bywictrj.cc',
    url: 'fyclass/page/fypage/',
    searchUrl: '/index/search_article?word=**&page=fypage',
    searchable: 2,
    quickSearch: 1,
    filterable: 0,
    play_parse: true,
    headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
        'Referer': 'https://laowd.bywictrj.cc/',
        'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8'
    },

    class_parse: async function () {
        let classes = [];
        try {
            let html = await hlFetch(rule.host);
            pdfa(html, '.slider-content a').forEach(function (item) {
                let name = hlClean(pdfh(item, 'a&&Text'));
                let href = pdfh(item, 'a&&href');
                if (name && href) classes.push({ type_id: href, type_name: name });
            });
        } catch (e) {}
        if (!classes.length) classes.push({ type_id: '/', type_name: '最新' });
        return { class: classes };
    },

    推荐: async function (tid, pg, filter, extend) {
        return await rule.一级.call(this, '/', '1', filter, extend);
    },

    一级: async function (tid, pg, filter, extend) {
        let path = (!tid || tid === '/') ? '' : String(tid);
        if (path && path.indexOf('/') !== 0) path = '/' + path;
        let url = rule.host + path + '/page/' + (pg || '1') + '/';
        let html = await hlFetch(url);
        let ctx = this;
        let d = [];
        pdfa(html, '.video-item').forEach(function (item) {
            let href = pdfh(item, 'a&&href');
            let title = hlClean(pdfh(item, '.title&&Text'));
            if (!href || !title) return;
            let onload = pdfh(item, 'img&&onload') || '';
            let m = onload.match(/'([^']+)'/);
            let pic = m ? m[1] : (pdfh(item, 'img&&src') || '');
            if (pic.indexOf('.gif') >= 0) return;
            d.push({
                title: title,
                url: hlAbs(href),
                desc: '',
                pic_url: hlPic(pic, ctx)
            });
        });
        return setResult(d);
    },

    搜索: async function (wd, quick, pg) {
        let ctx = this;
        let body = await hlFetch(rule.host + '/index/search_article', {
            method: 'POST',
            data: { word: wd, page: pg || '1' }
        });
        let root = body;
        if (typeof body === 'string') {
            try { root = JSON.parse(body); } catch (e) { root = {}; }
        }
        let list = (root && root.data && root.data.list) || [];
        let d = [];
        list.forEach(function (item) {
            if (!item.id || !item.title) return;
            d.push({
                title: hlClean(item.title),
                url: rule.host + '/archives/' + item.id + '.html',
                desc: item.created_date || '',
                pic_url: hlPic(item.thumb || '', ctx)
            });
        });
        return setResult(d);
    },

    二级: async function (ids) {
        let { input } = this;
        let url = hlAbs(input || (ids && ids[0]));
        let html = await hlFetch(url);
        let title = hlClean(pdfh(html, 'title&&Text')) || '黑料不打烊';
        let playUrl = '';
        let config = pdfh(html, '.dplayer&&config') || '';
        if (config) {
            try {
                let obj = JSON.parse(config.replace(/&quot;/g, '"').replace(/&amp;/g, '&'));
                playUrl = (obj.video && obj.video.url) || '';
            } catch (e) {}
        }
        return {
            vod_id: url,
            vod_name: title,
            vod_pic: '',
            vod_play_from: '在线',
            vod_play_url: '播放$' + (playUrl || url)
        };
    },

    lazy: async function (flag, id, flags) {
        let url = String(id || '');
        let header = {
            'User-Agent': rule.headers['User-Agent'],
            'Referer': rule.host + '/'
        };
        if (url.indexOf('.m3u8') >= 0 || url.indexOf('.mp4') >= 0) {
            return { parse: 0, url: url, header: header };
        }
        return { parse: 1, url: hlAbs(url), header: header };
    },

    proxy_rule: async function (params) {
        let { input } = this;
        let url = (params && params.url) || input;
        if (!url) return [404, 'text/plain', 'not found'];
        url = decodeURIComponent(String(url).replace(/^.*[?&]url=/, ''));
        let type = url.indexOf('.png') >= 0 ? 'png' : 'jpeg';
        let data = await hlFetch(url, { buffer: 2 });
        if (data && typeof data === 'object' && data.content != null) data = data.content;
        let lib = (typeof CryptoJSW !== 'undefined') ? CryptoJSW
            : (typeof CryptoJS !== 'undefined') ? CryptoJS : null;
        if (!lib) return [404, 'text/plain', 'CryptoJS not available'];
        let decrypted = lib.AES.decrypt(
            { ciphertext: lib.enc.Base64.parse(String(data).trim()) },
            lib.enc.Utf8.parse('f5d965df75336270'),
            {
                iv: lib.enc.Utf8.parse('97b60394abc2fbe1'),
                mode: lib.mode.CBC,
                padding: lib.pad.Pkcs7
            }
        ).toString(lib.enc.Base64);
        return [200, 'image/' + type, 'data:image/' + type + ';base64,' + decrypted, null, 1];
    }
};
