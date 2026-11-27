-- 新增两个分类：果蔬、罐头；把对应商品从「其他 / 肉类海鲜 / 酱料调味」挪过来，并重排分类顺序。
-- 以后再调整分类：用网页后台「分类管理」，不用再写 SQL。

INSERT INTO category (id, name, name_en, emoji, description, description_en, sort) VALUES
    ('produce', '果蔬', 'Fruit & Veg', '🥬', '新鲜蔬菜水果、冷冻果蔬', 'Fresh and frozen fruit & vegetables', 1),
    ('canned', '罐头', 'Canned Food', '🥫', '水果罐头、午餐肉、鱼罐头', 'Canned fruit, luncheon meat and fish', 6);

-- 其余分类顺序：特价 0、果蔬 1、肉类 2、速冻 3、米面 4、酱料 5、罐头 6、速食 7、零食 8、饮料 9、日用 10、其他 11
UPDATE category SET sort = 2 WHERE id = 'meat';
UPDATE category SET sort = 3 WHERE id = 'frozen';
UPDATE category SET sort = 4 WHERE id = 'rice';
UPDATE category SET sort = 5 WHERE id = 'sauce';
UPDATE category SET sort = 7, description = '泡面、拌面、八宝粥、即食', description_en = 'Noodles, porridge and ready meals' WHERE id = 'instant';
UPDATE category SET sort = 8 WHERE id = 'snack';
UPDATE category SET sort = 9 WHERE id = 'drink';
UPDATE category SET sort = 10 WHERE id = 'daily';
UPDATE category SET sort = 11, description = '豆腐、干货、滋补等', description_en = 'Tofu, dried goods and tonics' WHERE id = 'other';

-- 果蔬：新鲜的 + 冷冻的
UPDATE product SET category_id = 'produce' WHERE id IN (
    'p106', 'p107', 'p108', 'p109', 'p110', 'p111',                 -- 糯玉米、金针菇、芥兰、龙眼、苦瓜、白萝卜
    'p875', 'p876', 'p877', 'p878', 'p879', 'p880', 'p881',         -- 冷冻芋头、藕片、凹唇姜、沙姜、柠檬叶、苦瓜、红辣椒
    'p882', 'p883', 'p884', 'p922'                                   -- 冷冻榴莲、菠萝蜜、蒸香蕉、毛豆
);

-- 罐头：水果罐头、肉 / 鱼罐头、酸笋 / 泡菜罐头、凉粉
UPDATE product SET category_id = 'canned' WHERE id IN (
    'p733', 'p734', 'p735', 'p736', 'p737', 'p747', 'p748', 'p749', 'p750',
    'p663', 'p664', 'p665', 'p689',
    'p666', 'p667'
);
