/*
@header({
  searchable: 2,
  filterable: 0,
  quickSearch: 1,
  title: '麻豆社',
  '类型': '影视',
  lang: 'ds'
})
*/

// 麻豆社 drpy 规则（TVBox-Win 用，安卓 TV 的 drpy 引擎也可加载）
// 与安卓版 csp_MaDou 同源：列表 article.excerpt，详情走嗅探。
// 换域名：改下面 rule.host；需要 Cookie 时填 rule.headers.Cookie。

function mdClean(s) {
    return String(s || '').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&')
        .replace(/[$#]/g, ' ').trim();
}

function mdAbs(url) {
    url = String(url || '').trim();
    if (!url) return '';
    if (url.indexOf('http') === 0) return url;
    if (url.indexOf('//') === 0) return 'https:' + url;
    return rule.host + (url.indexOf('/') === 0 ? url : '/' + url);
}

async function mdFetch(url) {
    return await request(url, { headers: rule.headers });
}

var rule = {
    类型: '影视',
    title: '麻豆社',
    desc: 'madou.club',
    host: 'https://madou.club',
    url: '/page/fypage',
    searchUrl: '/page/fypage?s=**',
    searchable: 2,
    quickSearch: 1,
    filterable: 0,
    play_parse: true,
    class_name: '全部',
    class_url: '1',
    headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
        'Referer': 'https://madou.club/',
        'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8'
    },

    推荐: '*',
    一级: 'article.excerpt;h2 a&&Text;img&&data-src;;h2 a&&href',
    搜索: '*',

    二级: async function (ids) {
        let { input } = this;
        let url = mdAbs(input || (ids && ids[0]));
        let title = '麻豆社', pic = '';
        try {
            let html = await mdFetch(url);
            title = mdClean(pdfh(html, 'h1&&Text') || pdfh(html, 'title&&Text')) || title;
            pic = pdfh(html, 'meta[property="og:image"]&&content') || '';
        } catch (e) {}
        return {
            vod_id: url,
            vod_name: title,
            vod_pic: mdAbs(pic),
            vod_play_from: '在线',
            vod_play_url: '播放$' + url
        };
    },

    lazy: async function (flag, id, flags) {
        return {
            parse: 1,
            url: mdAbs(id),
            header: {
                'User-Agent': rule.headers['User-Agent'],
                'Referer': rule.host + '/'
            }
        };
    }
};
