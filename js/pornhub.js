/*
@header({
  searchable: 2,
  filterable: 0,
  quickSearch: 1,
  title: 'PornHub',
  '类型': '影视',
  lang: 'ds'
})
*/

// cn.pornhub.com drpy 规则（TVBox-Win 用，安卓 TV 的 drpy 引擎也可加载）
// 用法：把本文件放到公开 https 空间，配置里 type:3、api 指向本文件地址。
// 换镜像域名 / 填自己的 Cookie：改下面 rule.host 与 rule.headers.Cookie。
// 说明：按该站公开页面结构编写，列表与直链均用正则多重兜底提取；
// 站点有年龄确认与地区限制，默认带 age_verified Cookie。

function phClean(s) {
    return String(s || '').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&')
        .replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/[$#]/g, ' ').trim();
}

function phParseList(html) {
    var d = [];
    var seen = {};
    // 按视频卡片切分，兼容 pcVideoListItem / videoblock 等类名
    var chunks = String(html || '').split(/pcVideoListItem|videoblock|videoBox/);
    for (var i = 1; i < chunks.length; i++) {
        var chunk = chunks[i].slice(0, 4000);
        var km = chunk.match(/viewkey=([A-Za-z0-9]+)/);
        if (!km || seen[km[1]]) continue;
        seen[km[1]] = true;
        var viewkey = km[1];

        var title = '';
        var tm = chunk.match(/<a[^>]+view_video\.php[^>]*title="([^"]+)"/)
            || chunk.match(/class="title"[^>]*>[\s\S]*?<a[^>]*>([\s\S]*?)<\/a>/)
            || chunk.match(/<img[^>]+alt="([^"]+)"/);
        if (tm) title = phClean(tm[1]);

        var pic = '';
        var pm = chunk.match(/data-thumb_url="([^"]+)"/)
            || chunk.match(/data-src="([^"]+)"/)
            || chunk.match(/<img[^>]+src="(https?:[^"]+)"/);
        if (pm && pm[1].indexOf('data:') !== 0) pic = pm[1].replace(/&amp;/g, '&');

        var desc = '';
        var dm = chunk.match(/class="duration"[^>]*>([^<]+)</)
            || chunk.match(/<var class="duration">([^<]+)<\/var>/);
        if (dm) desc = phClean(dm[1]);
        var vm = chunk.match(/class="views"[^>]*>[\s\S]*?<var>([^<]+)<\/var>/);
        if (vm) desc = desc ? desc + ' · ' + phClean(vm[1]) : phClean(vm[1]);

        d.push({
            title: title || viewkey,
            pic_url: pic,
            desc: desc,
            url: rule.host + '/view_video.php?viewkey=' + viewkey,
            id: viewkey
        });
    }
    return d;
}

function phQualities(html) {
    var map = {};
    var text = String(html || '');
    var re = /"quality"\s*:\s*"?(\d+)"?[^}]*?"videoUrl"\s*:\s*"([^"]+)"/g;
    var m;
    while ((m = re.exec(text)) !== null) {
        map[m[1]] = m[2].replace(/\\\//g, '/').replace(/\\u0026/g, '&');
    }
    if (!Object.keys(map).length) {
        re = /"videoUrl"\s*:\s*"([^"]+)"[^}]*?"quality"\s*:\s*"?(\d+)"?/g;
        while ((m = re.exec(text)) !== null) {
            map[m[2]] = m[1].replace(/\\\//g, '/').replace(/\\u0026/g, '&');
        }
    }
    if (!Object.keys(map).length) {
        m = text.replace(/\\\//g, '/').match(/https:[^"' ]+\.m3u8[^"' ]*/);
        if (m) map['HLS'] = m[0];
    }
    return Object.keys(map)
        .sort(function (a, b) { return (parseInt(b) || 0) - (parseInt(a) || 0); })
        .map(function (q) { return { quality: q, url: map[q] }; });
}

function phMeta(html, property) {
    var m = String(html || '').match(
        new RegExp('<meta[^>]+property="' + property + '"[^>]+content="([^"]*)"'));
    return m ? phClean(m[1]) : '';
}

async function phFetch(url) {
    return await request(url, { headers: rule.headers });
}

var rule = {
    类型: '影视',
    title: 'PornHub',
    desc: 'cn.pornhub.com',
    host: 'https://cn.pornhub.com',
    url: '/video?o=fyclass&page=fypage',
    searchUrl: '/video/search?search=**&page=fypage',
    searchable: 2,
    quickSearch: 1,
    filterable: 0,
    play_parse: true,
    class_name: '最新&最热门&评分最高&观看最多&最长',
    class_url: 'mr&ht&tr&mv&lg',
    headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
        'Referer': 'https://cn.pornhub.com/',
        'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8',
        'Cookie': 'age_verified=1; accessAgeDisclaimerPH=1; accessAgeDisclaimerUK=1; cookieConsent=3'
    },

    推荐: async function (tid, pg, filter, extend) {
        let html = await phFetch(rule.host + '/video?o=ht&page=1');
        return setResult(phParseList(html));
    },

    一级: async function (tid, pg, filter, extend) {
        let { input } = this;
        let html = await phFetch(input);
        return setResult(phParseList(html));
    },

    二级: async function (ids) {
        let { input } = this;
        let html = await phFetch(input);
        let km = String(input).match(/viewkey=([A-Za-z0-9]+)/);
        let viewkey = km ? km[1] : '';
        let title = phMeta(html, 'og:title');
        if (!title) {
            let tm = String(html).match(/<h1[^>]*>([\s\S]*?)<\/h1>/);
            if (tm) title = phClean(tm[1]);
        }
        let qualities = phQualities(html);
        let playUrl = qualities.length
            ? qualities.map(function (q) {
                let label = q.quality === 'HLS' ? 'HLS' : q.quality + 'p';
                return label + '$' + viewkey + '@' + q.quality;
            }).join('#')
            : '嗅探$' + viewkey;
        return {
            vod_id: viewkey,
            vod_name: title || viewkey,
            vod_pic: phMeta(html, 'og:image'),
            vod_content: phMeta(html, 'og:description'),
            vod_play_from: 'PornHub',
            vod_play_url: playUrl
        };
    },

    搜索: async function (wd, quick, pg) {
        let { input } = this;
        let html = await phFetch(input);
        return setResult(phParseList(html));
    },

    lazy: async function (flag, id, flags) {
        let parts = String(id || '').split('@');
        let viewkey = parts[0];
        let quality = parts[1] || '';
        let detail = rule.host + '/view_video.php?viewkey=' + viewkey;
        let html = await phFetch(detail);
        let qualities = phQualities(html);
        let picked = qualities.filter(function (q) { return q.quality === quality; })[0]
            || qualities[0];
        let header = {
            'User-Agent': rule.headers['User-Agent'],
            'Referer': detail
        };
        if (picked) return { parse: 0, url: picked.url, header: header };
        return { parse: 1, url: detail, header: header };
    }
};
