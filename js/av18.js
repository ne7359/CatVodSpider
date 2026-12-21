/*
@header({
  searchable: 2,
  filterable: 0,
  quickSearch: 1,
  title: '18av',
  '类型': '影视',
  lang: 'ds'
})
*/

// 18av drpy 规则（TVBox-Win 用，安卓 TV 的 drpy 引擎也可加载）
// 与安卓版 csp_Av18 同源：列表 .post，详情走嗅探。
// 换域名：改下面 rule.host；需要 Cookie 时填 rule.headers.Cookie。

function avClean(s) {
    return String(s || '').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&')
        .replace(/[$#]/g, ' ').trim();
}

function avAbs(url) {
    url = String(url || '').trim();
    if (!url) return '';
    if (url.indexOf('http') === 0) return url;
    if (url.indexOf('//') === 0) return 'https:' + url;
    return rule.host + (url.indexOf('/') === 0 ? url : '/' + url);
}

async function avFetch(url) {
    return await request(url, { headers: rule.headers });
}

var rule = {
    类型: '影视',
    title: '18av',
    desc: '18av.mm-cg.com',
    host: 'https://18av.mm-cg.com',
    homeUrl: '/zh/',
    url: '/zh/chinese_list/all/fypage.html',
    searchUrl: '/zh/dt_search/all/**/fypage.html',
    searchable: 2,
    quickSearch: 1,
    filterable: 0,
    play_parse: true,
    class_name: '中文字幕',
    class_url: '1',
    headers: {
        'User-Agent': 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36',
        'Referer': 'https://18av.mm-cg.com/',
        'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8'
    },

    推荐: '*',
    一级: '.post;h3 a&&Text;img&&src;.meta&&Text;h3 a&&href',
    搜索: '*',

    二级: async function (ids) {
        let { input } = this;
        let url = avAbs(input || (ids && ids[0]));
        let title = '18av', pic = '';
        try {
            let html = await avFetch(url);
            title = avClean(pdfh(html, 'h1&&Text') || pdfh(html, 'title&&Text')) || title;
            pic = pdfh(html, 'meta[property="og:image"]&&content') || '';
        } catch (e) {}
        return {
            vod_id: url,
            vod_name: title,
            vod_pic: avAbs(pic),
            vod_play_from: '在线',
            vod_play_url: '播放$' + url
        };
    },

    lazy: async function (flag, id, flags) {
        return {
            parse: 1,
            url: avAbs(id),
            header: {
                'User-Agent': rule.headers['User-Agent'],
                'Referer': rule.host + '/'
            }
        };
    }
};
