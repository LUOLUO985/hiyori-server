-- 小程序审核：定位改成「个人好物记事本」，首页文案去掉门店 / 特价 / 到店有售之类的经营字样。
-- 只改显示文字，商品、价格数据都不动；以后想换回去，在小程序「首页轮播图（管理员）」里直接改即可。

UPDATE banner SET
    title = '一条街，一口家乡味', title_en = 'A Taste of Home',
    sub = '近 800 款亚洲食品图鉴，随手记下心仪的', sub_en = 'A catalog of nearly 800 Asian groceries'
WHERE id = 1;

UPDATE banner SET
    sub = '底料、蘸料、丸子、肥牛，一页看全', sub_en = 'Soup bases, sauces, meatballs and beef rolls'
WHERE id = 2;

UPDATE banner SET
    title = '本周精选', title_en = 'This Week''s Picks',
    sub = '挑几样值得一看的好物', sub_en = 'A few favorites worth a look'
WHERE id = 3;

UPDATE home_section SET
    title = '本周精选', title_en = 'This Week''s Picks',
    sub = '值得一看的好物', sub_en = 'Worth a look'
WHERE id = 'deals';

UPDATE category SET
    name = '精选推荐', name_en = 'Picks', emoji = '⭐',
    description = '值得一看的好物', description_en = 'Favorites worth a look'
WHERE id = 'deals';

-- 商品备注：「另售」「随机发货」这类售卖字样改成参考说明
--   整箱 24罐：€43.20        → 整箱 24罐，参考价 €43.20
--   单包（20g）另售：€0.99   → 单包（20g），参考价 €0.99
--   罐身图案随机发货          → 罐身图案多款随机
UPDATE product SET
    remark    = REPLACE(REPLACE(REPLACE(remark, '另售', ''), '：€', '，参考价 €'), '随机发货', '多款随机'),
    remark_en = REPLACE(REPLACE(remark_en, ' also sold: €', ', approx. €'), ': €', ', approx. €')
WHERE remark <> '' OR remark_en <> '';
