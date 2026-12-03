# 03 — 网络安全配置:放行局域网明文,百度接口钉死 TLS

**Status:** ready-for-agent
**Remote:** —
**Type:** task
**Blocked by:** —

外部模式通常跑在局域网(`http://192.168.x.x:8000`),而当前配置只放行回环。
Android 的域名白名单既不支持网段也不能按用户输入动态放行,所以默认必须放开明文;
同时把带访问密钥的百度接口反向钉死成 TLS-only,把真正在乎的那条属性留住。

## 范围

### `app/src/main/res/xml/network_security_config.xml`

```xml
<network-security-config>
    <!-- 外部代理通常跑在局域网明文 HTTP。Android 无法按运行时输入的地址动态放行,
         所以默认放行明文,再对带访问密钥的域名反向禁止。 -->
    <base-config cleartextTrafficPermitted="true">
        <trust-anchors>
            <certificates src="system" />
        </trust-anchors>
    </base-config>

    <!-- 百度接口(pan.baidu.com)与直链 CDN(*.baidu.com) 强制 TLS:
         防止重定向把 access_token / dlink 降到明文。 -->
    <domain-config cleartextTrafficPermitted="false">
        <domain includeSubdomains="true">baidu.com</domain>
        <domain includeSubdomains="true">baidupcs.com</domain>
    </domain-config>
</network-security-config>
```

- 删掉原先把 `127.0.0.1` / `localhost` 单列放行的 domain-config(已被 base-config 覆盖)。
- 注释里的理由必须留着:下一个人看到「全 App 放开明文」时要知道为什么,以及百度那两条
  为什么不能一起放开。

### 代码侧

- 不改任何 Kotlin 代码。`HealthProbe`(04)、ExoPlayer 的 `DefaultHttpDataSource`、
  Ktor OkHttp 客户端都自动遵循这份配置。

## 验收

`./gradlew assembleDebug` 通过,真机:

1. 局域网起 `hls_pan`(例如 `http://192.168.1.10:8000`),用系统浏览器能打开
   `http://192.168.1.10:8000/health`;App 的「测试连接」(04 票)填
   `http://192.168.1.10:8000` 显示 `连接成功`。
2. 播放走局域网明文外部服务:能播、能拖动;`logcat` 无
   `Cleartext HTTP traffic to ... not permitted`。
3. 反向约束有效:`adb shell` 无法直接构造 http 请求,用 04 票的「测试连接」输入
   `http://pan.baidu.com` → 报明文被拦(这条路径只验证拦截生效,不要求可读文案)。
4. 本地模式播放(127.0.0.1 明文)不受影响。
5. 下载仍正常(`/pcs/file`、`filemetas` 全走 https,行为不变)。

## 不做

- 不做用户可选的「允许/禁止明文」开关(系统策略是编译期静态的,运行期开关只能骗自己)。
- 不列具体局域网 IP 白名单(用户地址未知,且家里路由器换网段就得重编译)。
- 不为外部服务引入自签证书信任锚(局域网 HTTPS 的成本不划算,明文 + 内网可信已够)。
- 不改百度域名之外任何第三方域名的策略。