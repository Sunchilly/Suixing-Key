package com.changan.carctrl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 用户协议与免责声明 / 开源许可。
 *
 * 这个页面是给使用者看的「边界说明」，不是装饰：
 * 写清独立开发、非官方、只服务自有车辆、凭据只留本机、控车风险自担、不得商用或再分发，
 * 以及源码使用的开源许可与商标归属。文案与登录页、README、LICENSE 保持同一口径。
 */
@Composable
fun LegalPage(onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) { Text("←", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface) }
                Spacer(Modifier.weight(1f))
                Text("协议与许可", fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(14.dp))
            Text("用户协议与免责声明", fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text("最近更新：2026-12", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))

            SxCard {
                SxSectionTitle("一、性质说明")
                Spacer(Modifier.height(6.dp))
                Body(
                    "随行是一个个人独立开发、自我维护的实验性客户端，用于作者本人查看自有车辆的状态并进行基础控制。" +
                        "本项目与长安汽车及其关联公司、经销商之间不存在隶属、合作、代理或授权关系，" +
                        "不是官方客户端，也不代表官方立场。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("二、账号与凭据")
                Spacer(Modifier.height(6.dp))
                Body(
                    "登录使用你本人在「长安引力域」已注册并绑定车辆的手机号，或通过官方 App 扫码授权。" +
                        "登录凭据（令牌、钥匙材料）只保存在本机应用私有目录，不上传到作者或任何第三方服务器；" +
                        "卸载应用即可清除。请勿把手机或导出的凭据交给他人。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("三、使用风险")
                Spacer(Modifier.height(6.dp))
                Body(
                    "远程控车依赖车辆、云端与网络的实时状态，可能出现下发失败、延迟或状态不同步。" +
                        "请在确保安全的前提下使用，不要把本应用作为唯一控车手段；" +
                        "在人员、车辆或财产可能受损的场景，一律以随车钥匙与现场判断为准。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("四、责任限制")
                Spacer(Modifier.height(6.dp))
                Body(
                    "本应用按「现状」提供，不附带任何明示或默示担保。因使用或无法使用本应用造成的车辆异常、" +
                        "数据丢失、账号受限、费用支出或其他损失，由使用者自行承担；作者不承担由此产生的直接或间接责任。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("五、使用范围")
                Spacer(Modifier.height(6.dp))
                Body(
                    "仅限个人学习研究与自己名下车辆使用。不得用于商业运营、代客控车、批量账号操作、" +
                        "规避官方风控或任何违反法律法规与平台规则的用途；不得将安装包二次打包后对外分发或售卖。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("六、商标与素材")
                Spacer(Modifier.height(6.dp))
                Body(
                    "「长安」「引力域」等名称、标识及车型外观相关的商标与著作权归其权利人所有，" +
                        "本应用仅在描述兼容性时提及，不主张任何权利，也不构成授权。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("七、数据与隐私")
                Spacer(Modifier.height(6.dp))
                Body(
                    "应用不接入第三方统计与广告 SDK，不做埋点上报。车况、轨迹等数据仅在本机展示与缓存；" +
                        "日志默认只写本机，且不记录手机号、验证码、钥匙材料与完整令牌。"
                )

                Spacer(Modifier.height(14.dp))
                SxSectionTitle("八、变更与终止")
                Spacer(Modifier.height(6.dp))
                Body(
                    "作者可能随时调整、暂停或停止本项目，也可能因上游接口变更导致某些功能失效。" +
                        "继续使用即视为接受更新后的条款；如不同意，请卸载并停止使用。"
                )
            }

            Spacer(Modifier.height(14.dp))

            SxCard {
                SxSectionTitle("开源许可")
                Spacer(Modifier.height(6.dp))
                Body(
                    "本项目的源码以 MIT 许可公开：你可以自由阅读、修改并用于个人学习，" +
                        "再分发时请保留版权声明与许可文本。仓库中的车型模型、图标与第三方原生库遵循各自许可，" +
                        "其中车辆数字钥匙相关的原生组件由第三方提供，仅随应用一起使用，不单独授权。"
                )
                Spacer(Modifier.height(10.dp))
                Body(
                    "使用条款与开源许可互不冲突：代码可以按 MIT 使用，但「官方接口的访问资格」与「商标使用权」" +
                        "并不随之授予，仍需遵守平台规则与法律。"
                )
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun Body(text: String) {
    Text(
        text,
        fontSize = 12.5.sp,
        lineHeight = 20.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
