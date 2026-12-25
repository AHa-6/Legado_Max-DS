package io.legado.app.model.login

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 登录页 useweb（辞晨版 loginUI 五方法协议）回归测试。
 *
 * 协议样本：爱丽丝书屋 `loginUi = "@js:\nalUiRenderClean();"`，
 * jsLib 生成 `<useweb>` HTML，页面只调用 loginUI.getData / setData / action / submit / close。
 */
class LoginUiUseWebTest {

    @Test
    fun classifySource_distinguishesInlineHtmlScriptAndNativeJson() {
        assertEquals(
            LoginUiUseWeb.SourceKind.INLINE_HTML,
            LoginUiUseWeb.classifySource("<useweb>\n<html></html>\n</useweb>"),
        )
        assertEquals(
            LoginUiUseWeb.SourceKind.INLINE_HTML,
            LoginUiUseWeb.classifySource("  <useweb><p>x</p></useweb>"),
        )
        assertEquals(
            LoginUiUseWeb.SourceKind.SCRIPT,
            LoginUiUseWeb.classifySource("@js:\nalUiRenderClean();"),
        )
        assertEquals(
            LoginUiUseWeb.SourceKind.SCRIPT,
            LoginUiUseWeb.classifySource("<js>buildLogin()</js>"),
        )
        assertEquals(
            LoginUiUseWeb.SourceKind.NATIVE_JSON,
            LoginUiUseWeb.classifySource("""[{"name":"账号","type":"text"}]"""),
        )
        assertEquals(LoginUiUseWeb.SourceKind.NATIVE_JSON, LoginUiUseWeb.classifySource(""))
        assertEquals(LoginUiUseWeb.SourceKind.NATIVE_JSON, LoginUiUseWeb.classifySource(null))
    }

    @Test
    fun shouldParseRowUiDefaults_skipsInlineUseWebButKeepsRowUiAndScripts() {
        assertFalse(LoginUiUseWeb.shouldParseRowUiDefaults("<useweb><html></html></useweb>"))
        assertFalse(LoginUiUseWeb.shouldParseRowUiDefaults("  <useweb><p>x</p></useweb>"))
        assertFalse(LoginUiUseWeb.shouldParseRowUiDefaults(""))
        assertFalse(LoginUiUseWeb.shouldParseRowUiDefaults(null))
        assertTrue(LoginUiUseWeb.shouldParseRowUiDefaults("""[{"name":"账号","type":"text"}]"""))
        assertTrue(LoginUiUseWeb.shouldParseRowUiDefaults("@js:\nalUiRenderClean();"))
        assertTrue(LoginUiUseWeb.shouldParseRowUiDefaults("<js>build()</js>"))
    }

    @Test
    fun scriptBody_extractsSupportedWrappersOnly() {
        assertEquals("alUiRenderClean();", LoginUiUseWeb.scriptBody("@js:\nalUiRenderClean();"))
        assertEquals("build()", LoginUiUseWeb.scriptBody("<js>build()</js>"))
        assertEquals("build()", LoginUiUseWeb.scriptBody("<js>\nbuild()\n</js>"))
        assertNull(LoginUiUseWeb.scriptBody("https://example.com/login"))
        assertNull(LoginUiUseWeb.scriptBody("<useweb><p>x</p></useweb>"))
        assertNull(LoginUiUseWeb.scriptBody(null))
    }

    @Test
    fun unwrapHtml_requiresClosedUseWebTag() {
        val wrapped = "\n<useweb>\n<!DOCTYPE html><html><body>hi</body></html>\n</useweb>\n"
        assertEquals("<!DOCTYPE html><html><body>hi</body></html>", LoginUiUseWeb.unwrapHtml(wrapped))
        assertNull(LoginUiUseWeb.unwrapHtml("<useweb><p>未闭合"))
        assertNull(LoginUiUseWeb.unwrapHtml("<useweb></useweb>"))
        assertNull(LoginUiUseWeb.unwrapHtml(""))
        assertNull(LoginUiUseWeb.unwrapHtml(null))
    }

    @Test
    fun parseRequest_acceptsBridgeShapesAndRejectsBadPayloads() {
        val get = LoginUiUseWeb.parseRequest("getData", """{"keys":["账号","密码"]}""")
        assertEquals(LoginUiUseWeb.Op.GET_DATA, get.op)
        assertEquals(listOf("账号", "密码"), get.keys)
        assertNull(get.error)

        val getString = LoginUiUseWeb.parseRequest("getData", """{"keys":"账号"}""")
        assertEquals(listOf("账号"), getString.keys)

        val set = LoginUiUseWeb.parseRequest(
            "setData",
            """{"values":{"源作者":" 辞晨 ","_act":"unlock","count":2,"flag":true,"nil":null}}""",
        )
        assertEquals(LoginUiUseWeb.Op.SET_DATA, set.op)
        assertEquals(
            mapOf("源作者" to " 辞晨 ", "_act" to "unlock", "count" to "2", "flag" to "true", "nil" to ""),
            set.values,
        )

        val action = LoginUiUseWeb.parseRequest(
            "action",
            """{"name":"alWebAction","values":{"_act":"login","账号":"a"}}""",
        )
        assertEquals(LoginUiUseWeb.Op.ACTION, action.op)
        assertEquals("alWebAction", action.name)
        assertEquals("login", action.values["_act"])
        assertNull(action.error)

        val submit = LoginUiUseWeb.parseRequest("submit", """{"values":{"账号":"a"}}""")
        assertEquals(LoginUiUseWeb.Op.SUBMIT, submit.op)

        val close = LoginUiUseWeb.parseRequest("close", "{}")
        assertEquals(LoginUiUseWeb.Op.CLOSE, close.op)

        assertNotNull(LoginUiUseWeb.parseRequest("unknown", "{}").error)
        assertNotNull(LoginUiUseWeb.parseRequest("action", """{"values":{}}""").error)
        assertNotNull(LoginUiUseWeb.parseRequest("action", """{"name":"a;alert(1)","values":{}}""").error)
        assertNotNull(LoginUiUseWeb.parseRequest("setData", "not-json").error)
        assertNotNull(LoginUiUseWeb.parseRequest("getData", "{}").error)
    }

    @Test
    fun scriptBuilders_preserveLoginArgumentAndReLoginViewContract() {
        val actionJs = LoginUiUseWeb.buildActionJs("alWebAction")
        assertNotNull(actionJs)
        assertTrue(actionJs!!.contains("typeof alWebAction === 'function'"))
        assertTrue(actionJs.contains("alWebAction(result)"))
        assertNull(LoginUiUseWeb.buildActionJs("foo(); alert(1)"))

        // 页面 loginUI.submit(values) 走 login(result)；工具栏 ✓ 走无参 login()（对齐原生 SourceLoginDialog）
        assertTrue(LoginUiUseWeb.SUBMIT_LOGIN_JS.contains("login(result)"))
        assertFalse(LoginUiUseWeb.SUBMIT_LOGIN_JS.contains("login()"))
        assertTrue(LoginUiUseWeb.TOOLBAR_LOGIN_JS.contains("login()"))
        assertFalse(LoginUiUseWeb.TOOLBAR_LOGIN_JS.contains("login(result)"))
        // 未实现 login 函数时抛错保留页面，而不是当作成功关闭
        assertTrue(LoginUiUseWeb.SUBMIT_LOGIN_JS.contains("throw new Error"))
        assertTrue(LoginUiUseWeb.TOOLBAR_LOGIN_JS.contains("throw new Error"))

        // 布尔 false（JSON 文本 false）拒绝登录；字符串 'false'（JSON 为 "\"false\""）不拒绝
        assertTrue(LoginUiUseWeb.isScriptRejected("false"))
        assertFalse(LoginUiUseWeb.isScriptRejected("true"))
        assertFalse(LoginUiUseWeb.isScriptRejected("\"false\""))
        assertFalse(LoginUiUseWeb.isScriptRejected(null))
    }

    @Test
    fun session_missingKeysAreOmittedSoPageCanFallBackToInitAuthor() {
        val stored = mapOf("账号" to "u1")
        val resolved = LoginUiUseWeb.resolveGetData(
            keys = listOf("账号", "源作者", "missing"),
            stored = stored,
            session = emptyMap(),
            overlay = emptyMap(),
        )
        assertEquals("u1", resolved["账号"])
        // 缺失键不放进结果 Map（Gson 不序列化 null），页面读到 undefined 才会回退 INIT.author
        assertFalse(resolved.containsKey("源作者"))
        assertFalse(resolved.containsKey("missing"))

        val json = io.legado.app.utils.GSON.toJson(resolved)
        assertFalse(json.contains("源作者"))
    }

    @Test
    fun session_externalOverlayWinsOverStoredAndIsNotPersistedBySubmit() {
        val stored = linkedMapOf("账号" to "old", "alLineMode" to "auto", "keep" to "v")
        val session = LoginUiUseWebSession(
            initialValues = mapOf("源作者" to "初始"),
            readStored = { LinkedHashMap(stored) },
            writeStored = {
                stored.clear()
                stored.putAll(it)
                true
            },
        )

        assertEquals("old", session.getData(listOf("账号"))["账号"])

        // 外部 upLoginData 覆盖同名已落盘 key，getData 必须读到新值
        session.mergeExternal(mapOf("账号" to "from-script", "alLineMode" to "manual", "temp" to "1"))
        val afterPush = session.getData(listOf("账号", "alLineMode", "temp"))
        assertEquals("from-script", afterPush["账号"])
        assertEquals("manual", afterPush["alLineMode"])
        assertEquals("1", afterPush["temp"])

        // prepareSubmit 不把 overlay 临时状态刷进 loginInfo
        val form = session.prepareSubmit(mapOf("账号" to "typed", "_act" to "login"))
        assertNotNull(form)
        assertEquals("typed", stored["账号"])
        assertEquals("auto", stored["alLineMode"])
        assertFalse(stored.containsKey("temp"))
        assertFalse(stored.containsKey("_act"))

        // 页面 setData 显式修改同名字段后，以用户输入为准
        assertTrue(session.setData(mapOf("alLineMode" to "user-picked")))
        assertEquals("user-picked", session.getData(listOf("alLineMode"))["alLineMode"])
        assertEquals("user-picked", stored["alLineMode"])
    }

    @Test
    fun session_finishActionCleansActWithoutOverwritingScriptWrites() {
        val stored = linkedMapOf("keep" to "v")
        val session = LoginUiUseWebSession(
            initialValues = emptyMap(),
            readStored = { LinkedHashMap(stored) },
            writeStored = {
                stored.clear()
                stored.putAll(it)
                true
            },
        )
        session.setData(mapOf("账号" to "typed", "_act" to "login"))
        assertEquals("login", stored["_act"])

        stored["token"] = "from-script"
        stored["账号"] = "changed-by-script"
        session.finishAction(mapOf("_act" to "login", "账号" to "typed"))
        assertEquals("from-script", stored["token"])
        assertEquals("changed-by-script", stored["账号"])
        assertFalse(stored.containsKey("_act"))
        assertFalse(session.values().containsKey("_act"))
    }

    @Test
    fun session_persistOnCloseMergesExternalOverlayWithoutOverwritingScriptWritesOrRevivingRemovedKeys() {
        val stored = linkedMapOf("账号" to "old", "keep" to "v")
        var writeCount = 0
        val session = LoginUiUseWebSession(
            initialValues = mapOf("账号" to "old", "keep" to "v"),
            readStored = { LinkedHashMap(stored) },
            writeStored = {
                writeCount++
                stored.clear()
                stored.putAll(it)
                true
            },
        )

        // 脚本直接写 source.putLoginInfo：新增 token、改 账号、删除 keep，并残留 _act
        stored["账号"] = "script-changed"
        stored["token"] = "tok-1"
        stored.remove("keep")
        stored["_act"] = "stale"

        // 先推 overlay 再 setData 同键：以用户后续 setData 为准，旧 overlay 不得回盖
        session.mergeExternal(mapOf("alLineMode" to "manual"))
        assertTrue(session.setData(mapOf("alLineMode" to "user-picked")))
        session.mergeExternal(mapOf("alManualLine" to "https://m.example.com", "_act" to "tmp"))

        assertTrue(session.persistOnClose())
        assertEquals("script-changed", stored["账号"])
        assertEquals("tok-1", stored["token"])
        assertFalse(stored.containsKey("keep"))
        assertFalse(stored.containsKey("_act"))
        assertEquals("user-picked", stored["alLineMode"])
        assertEquals("https://m.example.com", stored["alManualLine"])

        // 幂等：再次关闭持久化不会重复写盘
        val writesAfterFirst = writeCount
        assertTrue(session.persistOnClose())
        assertEquals(writesAfterFirst, writeCount)
    }

    @Test
    fun session_persistOnCloseNoOpWhenNothingPendingAndPropagatesWriteFailure() {
        val stored = linkedMapOf("账号" to "u1")
        var writes = 0
        val cleanSession = LoginUiUseWebSession(
            initialValues = mapOf("账号" to "u1"),
            readStored = { LinkedHashMap(stored) },
            writeStored = {
                writes++
                true
            },
        )
        assertTrue(cleanSession.persistOnClose())
        assertEquals(0, writes)

        val failingSession = LoginUiUseWebSession(
            initialValues = emptyMap(),
            readStored = { linkedMapOf("a" to "1") },
            writeStored = { false },
        )
        failingSession.mergeExternal(mapOf("b" to "2"))
        assertFalse(failingSession.persistOnClose())
    }

    @Test
    fun theme_usesCardContrastAndLetsPageStylesOverrideDefaults() {
        val card = 0xFFF5F5F5.toInt()
        val text = 0xDE000000.toInt()
        val light = LoginUseWebPalette.fromArgb(card, text, -1)
        assertEquals(text, LoginUseWebPalette.contrastOn(card))
        assertEquals("#000000", light.onAccent)
        assertEquals("#5d5d5d", light.muted)
        assertEquals("#ececec", light.fieldBg)
        assertEquals("#c4c4c4", light.border)
        val pageStyle = "<style>:root{--login-accent:#123456}body{padding:8px}</style>"
        val html = LoginUiUseWeb.injectBridgeIntoHtml(
            "<html><head>$pageStyle</head><body></body></html>", "", light,
        )
        assertTrue(html.contains("color-scheme:light"))
        assertTrue(html.contains("padding:12px 24px 24px"))
        assertTrue(html.contains("--login-bg:#f5f5f5"))
        assertTrue(html.contains("--login-accent:#ffffff"))
        assertTrue(html.indexOf("--login-accent:#ffffff") < html.indexOf(pageStyle))
        val dark = LoginUseWebPalette.fromArgb(0xFF303030.toInt(), -1, 0xFF003344.toInt())
        assertEquals(-1, LoginUseWebPalette.contrastOn(0xFF303030.toInt()))
        val fragment = LoginUiUseWeb.injectBridgeIntoHtml("<p>x</p>", "", dark)
        assertTrue(fragment.contains("color-scheme:dark"))
        assertTrue(fragment.contains("--login-on-accent:#ffffff"))
    }

    @Test
    fun layout_reportsGrowthAndShrinkWithoutRepeatingBottomPaddingOrUnchangedSize() {
        val script = LoginUiUseWeb.buildBridgeScript("nativeLayout", "__done")
        val harness = """
            var frame, changed, reports = [], bottom = 94, box = {top:10, height:100, bottom:110};
            var document = {
                readyState: 'complete', documentElement: {clientWidth:300},
                body: {getBoundingClientRect:function(){return box;}},
                createRange:function(){return {
                    selectNodeContents:function(){},
                    getBoundingClientRect:function(){return {bottom:bottom};}
                };}
            };
            var window = {
                innerWidth:320, addEventListener:function(){}, setTimeout:function(){},
                getComputedStyle:function(){return {paddingBottom:'16px'};},
                requestAnimationFrame:function(cb){frame=cb; return 1;},
                MutationObserver:function(cb){changed=cb; this.observe=function(){};},
                nativeLayout:{reportLayout:function(h,w){reports.push([h,w]);}}
            };
            $script
            frame();
            changed(); frame();
            bottom=150.8; changed(); frame();
            box.height=64; bottom=58; changed(); frame();
            JSON.stringify(reports);
        """.trimIndent()
        assertEquals("[[100,320],[157,320],[64,320]]", RhinoScriptEngine.eval(harness).toString())
    }

    @Test
    fun layout_convertsCssToMeasuredPixelsAndRejectsInvalidSizes() {
        val size = LoginUiUseWeb.ContentSize(101.0, 320.0)
        assertEquals(253, size.heightPx(800))
        assertEquals(101, size.heightPx(320))
        assertNull(size.heightPx(0))
        assertNull(LoginUiUseWeb.ContentSize(1_000_001.0, 320.0).heightPx(800))
        assertNull(LoginUiUseWeb.ContentSize(Double.NaN, 320.0).heightPx(800))
        assertNull(LoginUiUseWeb.ContentSize(100.0, 0.0).heightPx(800))
        assertNull(LoginUiUseWeb.ContentSize(100.0, Double.POSITIVE_INFINITY).heightPx(800))
    }

    @Test
    fun bridgeScript_exposesExactlyFivePromiseMethodsWithoutEvalOrJavaLeak() {
        val bridgeName = "nativeBridgeAbc123"
        val callbackName = "__loginUiCbXyz789"
        val script = LoginUiUseWeb.buildBridgeScript(bridgeName, callbackName)
        assertFalse(Regex("""\beval\s*\(""").containsMatchIn(script))
        assertFalse(script.contains("new Function"))
        assertFalse(script.contains("</script", ignoreCase = true))

        val bindings = ScriptBindings()
        val scope = bindings
        val harness = """
            var window = {};
            window.__calls = [];
            window['$bridgeName'] = {
                request: function(method, payload, id) {
                    window.__calls.push([method, payload, id]);
                }
            };
            $script
            var own = Object.getOwnPropertyNames(window.loginUI);
            var protoObj = Object.getPrototypeOf(window.loginUI);
            window.__settled = '';
            window.__rejected = '';
            window.__u2028 = '';
            window.__p = window.loginUI.getData({keys: ['账号']});
            window.__isPromise = !!(window.__p && typeof window.__p.then === 'function');
            window.__p.then(function(v) { window.__settled = typeof v + ':' + v['账号']; });
            window.__p2 = window.loginUI.getData({keys: ['line']});
            window.__p2.then(function(v) { window.__u2028 = v['line']; });
            window.__e = window.loginUI.close();
            window.__e.then(null, function(e) { window.__rejected = String(e.message || e); });
            JSON.stringify({
                own: own,
                protoIsObjectProto: protoObj === Object.prototype,
                isPromise: window.__isPromise,
                bridgePropGone: Object.getOwnPropertyNames(window).indexOf('$bridgeName') === -1,
                uiType: typeof window.loginUI,
                sourceType: typeof window.source,
                cacheType: typeof window.cache,
                javaToastFn: typeof (window.java ? window.java.toast : null) === 'function',
                callsCount: window.__calls.length,
                closeType: typeof window.loginUI.close
            });
        """.trimIndent()
        val jsResult = RhinoScriptEngine.eval(harness, scope, null).toString()
        assertTrue(jsResult, jsResult.contains("\"protoIsObjectProto\":true"))
        assertTrue(jsResult, jsResult.contains("\"isPromise\":true"))
        assertTrue(jsResult, jsResult.contains("\"bridgePropGone\":true"))
        assertTrue(jsResult, jsResult.contains("\"uiType\":\"object\""))
        assertTrue(jsResult, jsResult.contains("\"javaToastFn\":false"))
        assertTrue(jsResult, jsResult.contains("\"sourceType\":\"undefined\""))
        assertTrue(jsResult, jsResult.contains("\"cacheType\":\"undefined\""))
        assertTrue(
            jsResult,
            jsResult.contains("\"own\":[\"getData\",\"setData\",\"action\",\"submit\",\"close\"]"),
        )
        assertTrue(jsResult, jsResult.contains("\"callsCount\":3"))

        val getReqId = RhinoScriptEngine.eval("window.__calls[0][2]", scope, null).toString()
        RhinoScriptEngine.eval(
            LoginUiUseWeb.buildDeliveryScript(
                callbackName,
                getReqId,
                success = true,
                jsonPayload = "{\"账号\":\"小明\"}",
            ),
            scope,
            null,
        )
        assertEquals("object:小明", RhinoScriptEngine.eval("window.__settled", scope, null).toString())

        // U+2028 与 </script> 在回传后保留原字符，不被改写为空格
        val lineReqId = RhinoScriptEngine.eval("window.__calls[1][2]", scope, null).toString()
        RhinoScriptEngine.eval(
            LoginUiUseWeb.buildDeliveryScript(
                callbackName,
                lineReqId,
                success = true,
                jsonPayload = "{\"line\":\"a\u2028b\u2029c</script>\"}",
            ),
            scope,
            null,
        )
        assertEquals("a\u2028b\u2029c</script>", RhinoScriptEngine.eval("window.__u2028", scope, null).toString())

        val closeId = RhinoScriptEngine.eval("window.__calls[2][2]", scope, null).toString()
        RhinoScriptEngine.eval(
            LoginUiUseWeb.buildDeliveryScript(callbackName, closeId, success = false, jsonPayload = "boom"),
            scope,
            null,
        )
        assertTrue(RhinoScriptEngine.eval("window.__rejected", scope, null).toString().contains("boom"))

        val wrappedCalls = RhinoScriptEngine.eval(
            """
            window.__calls.length = 0;
            window.loginUI.setData({ values: { '账号': 'wrapped' } });
            window.loginUI.action('doLogin', { values: { '账号': 'wrapped' } });
            window.loginUI.submit({ values: { '账号': 'wrapped' } });
            window.loginUI.setData({ values: 'v1', '账号': 'u1' });
            JSON.stringify(window.__calls.map(function(c) {
                var body = JSON.parse(c[1]);
                return [c[0], body.values];
            }));
            """.trimIndent(),
            scope,
            null,
        ).toString()
        val normalized = io.legado.app.utils.GSON.fromJsonArray<List<Any>>(wrappedCalls).getOrNull().orEmpty()
        assertEquals(4, normalized.size)
        for (index in 0..2) {
            assertEquals(mapOf("账号" to "wrapped"), normalized[index][1])
        }
        assertEquals(mapOf("values" to "v1", "账号" to "u1"), normalized[3][1])
    }

    @Test
    fun deliveryScript_escapesForJsWithoutLosingLineSeparators() {
        val js = LoginUiUseWeb.buildDeliveryScript(
            "__cb",
            "req1",
            success = true,
            jsonPayload = "{\"s\":\"</script>\u2028\u2029\"}",
        )
        assertFalse(js.contains("</script", ignoreCase = true))
        assertFalse(js.contains('\u2028'))
        assertFalse(js.contains('\u2029'))
        assertTrue(js.contains("\\u2028"))
        assertTrue(js.contains("\\u2029"))
    }

    @Test
    fun injectBridgeIntoHtml_placesBridgeBeforeCspMetaAndPageScripts() {
        val html = "<!DOCTYPE html><html><head><meta http-equiv=\"Content-Security-Policy\" content=\"script-src 'self'\"><script>1</script></head><body></body></html>"
        val palette = LoginUseWebPalette.fromArgb(-1, 0, 0)
        val script = "window.__bridgeOk=1;"
        val injected = LoginUiUseWeb.injectBridgeIntoHtml(html, script, palette)
        val csp = injected.indexOf("Content-Security-Policy")
        assertTrue(injected.indexOf(script) in 0 until csp)
        assertTrue(injected.indexOf("--login-bg:") in 0 until csp)
        assertTrue(LoginUiUseWeb.injectBridgeIntoHtml("<p>x</p>", script, palette).contains(script))
        assertFalse(
            LoginUiUseWeb.injectBridgeIntoHtml("<html><body>x</body></html>", "var s='</script>';", palette)
                .contains("</script>';"),
        )
    }

    @Test
    fun collectInputsJs_skipsUncheckedRadioAndCollectsSelectTextarea() {
        val js = LoginUseWebDomCollectScript.collectJs
        assertTrue(js.contains("input[name],select[name],textarea[name]"))
        assertTrue(js.contains(".checked"))
        assertTrue(js.contains("es[i].checked"))
    }

    @Test
    fun reLoginViewTracker_flagsReloadRequestedDuringScriptAndResetsPerRun() {
        val tracker = LoginUseWebReloadTracker()
        assertFalse(tracker.consumeAndReset())
        tracker.markReloadRequested()
        assertTrue(tracker.consumeAndReset())
        assertFalse(tracker.consumeAndReset())
    }

    @Test
    fun sessionScope_jsLibFunctionsSeeSessionBindingsAndDoNotPolluteSharedScope() = runBlocking {
        // 复刻 S1：jsLib 中定义的函数裸读 source/java，调用方在链式子层；会话引擎须让二者同词法作用域
        val jsLib = """
            var libMarker = (typeof libMarker === 'undefined' ? 0 : libMarker) + 1;
            function readAuthorFromLib() {
                return String(source.get('alAuthor') || '') + '|' + String(result.get('suffix') || '');
            }
            function addInLib(n) { return Number(n) + 1; }
        """.trimIndent()
        val loginUrl = """
            function makeHtml() {
                return '<useweb><p>' + readAuthorFromLib() + '</p></useweb>';
            }
            function bump() { return addInLib(41); }
        """.trimIndent()
        val engine = LoginUiUseWebScriptEngine(
            jsLib = jsLib,
            loginJs = loginUrl,
            configureBindings = {
                put("source", mapOf("alAuthor" to "辞晨"))
            },
        )
        try {
            val html = engine.eval(
                "makeHtml()",
                mapOf("suffix" to "S"),
                coroutineContext = coroutineContext,
            )?.toString()
            assertEquals("<useweb><p>辞晨|S</p></useweb>", html)

            // 换 result 后再次执行：同一作用域内 result 已刷新
            val bumped = engine.eval(
                "bump()",
                mapOf("suffix" to "T"),
                coroutineContext = coroutineContext,
            )
            assertEquals(42, (bumped as Number).toInt())

            // 其他独立作用域不应看到本次会话注册的函数（不污染共享全局）
            val freshBindings = ScriptBindings()
            assertEquals(
                "undefined",
                RhinoScriptEngine.eval("typeof makeHtml", freshBindings, null).toString(),
            )
            assertEquals(
                "undefined",
                RhinoScriptEngine.eval("typeof readAuthorFromLib", freshBindings, null).toString(),
            )
        } finally {
            engine.close()
        }
    }
}
