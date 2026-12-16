# 红外协议与真机验证

**验证进度**　已有 COOLIX 开机成功的实机反馈。MIDEA 和扩展指令仍需按机型验证。 [IRremoteESP8266 支持表](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/SupportedProtocols.md)中未查到 RN10L3(82S) 明确匹配。以下是参考库的协议笔记，不能当作原装遥控器实测波形。参考版本见[第三方说明](THIRD_PARTY_NOTICES.md)。

## Android 发射

通过 PackageManager.FEATURE_CONSUMER_IR、ConsumerIrManager、hasIrEmitter() 和 getCarrierFrequencies() 分别检查。记录厂商返回 null、空范围、异常、38 kHz 是否在可用范围。诊断页允许明确区分“未报告频率”和“不支持”。在单独工作线程串行调用 transmit(38000, pattern)，正整数微秒交替表示发射和间隔，第一项为发射。相邻静默要合并，总长须小于 2 秒。成功返回只说明调用完成。见 [Android API](https://developer.android.com/reference/android/hardware/ConsumerIrManager)。

## 编码参考

两者均按高字节、高位在前，以下时间单位为微秒。模式 0 制冷、1 抽湿、2 自动、3 制热。两者常规摄氏编码均覆盖 17–30℃。说明书写 16–30℃，首版禁止无提示把 16 改成 17。送风另行处理。自动、抽湿禁用手调风速。目前不支持 1% 精调和睡眠。独立键与定时实验见下文。

### MIDEA 48 位

[数据结构](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Midea.h) · [发送与校验](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Midea.cpp) · [上游测试](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/test/ir_Midea_test.cpp)

- 参考复位状态 A1 82 6F FF FF 62。保留未知位。按发送顺序下标从 0 起，字节 1 的 bit7 电源、bit6 睡眠、bit4..3 风速（自动/低/中/高 = 0/1/2/3）、bit2..0 模式。字节 2 的 bit5 为华氏标志，发摄氏时清零，低 5 位为 T−17，保留最高两位。送风模式编码 4。
- 字节 5 校验为 rev8((-sum(rev8(b[i]), i=0..4)) & 255)，rev8 为单字节位反转。Java 使用 int 和无符号掩码。单测先验证复位向量校验 0x62。
- 头 4480/4480，每位 560/560 表示 0，560/1680 表示 1，尾 560/5600。整帧后再发一次含头尾的整帧按位反码（含校验）。结尾留充分静默，参考 sendMidea。

### COOLIX 24 位

[数据结构](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Coolix.h) · [发送实现](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Coolix.cpp) · [上游测试](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/test/ir_Coolix_test.cpp) · [重复次数](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/IRremoteESP8266.h)

- 默认 B2 1F C8，独立关机 B2 7B E0。普通帧第 2 字节高 3 位为风速，低/中/高 = 4/2/1，自动风在制冷制热用 5、自动抽湿用 0。第 3 字节高半字节按 17 到 30℃ 顺序查表 0,1,3,2,6,7,5,4,C,D,9,8,A,B。bit3..2 为模式。送风按抽湿模式配温度码 E。
- 每个字节紧跟自己的反码，因此关机在线上为 B2 4D 7B 84 E0 1F。头 4692/4416，每位 552/552 或 552/1656，尾 552/5244。参考库默认额外重复一次，共两帧。协议内重复与网络重试分开。

## 失败时如何定位

1. 同一位置用华为智能遥控和原装遥控器作对照。先验证手机实际发光、方向、距离，再排查编码。标准 Android API 没有红外学习接口。[华为自定义学习说明](https://consumer.huawei.com/cn/support/content/zh-cn00410399/)不能证明本机能导出空调波形。
2. 若两协议均失败或只有部分功能可用，再考虑借用 ESP32 和匹配载波的解调接收头。按[项目 FAQ](https://github.com/crankyoldgit/IRremoteESP8266/wiki/Frequently-Asked-Questions)使用 IRrecvDumpV2/V3，优先采原装遥控器。保存完整 raw、协议、位数、重复帧和遥控器 LCD 状态，确认缓冲区没有截断。常规解调头无法精确测出载波频率。
3. 固定制冷自动风，依次采 24、25、26、27℃，同一状态重复采集。再固定 26℃ 单独变模式、风速，独立采关机。比较原装与手机波形。已识别协议可动态生成，无需录遍所有组合。无法解码时仅开放已验证的原始预设，禁用未测试项。

## 0.3 参考与限制

- [本机型说明书](https://dsdcp.smartmidea.net/mcsp/prod/20240326/adb457b839fa4ee2b54ad4eac87d058b.pdf)第 4–9 页。左右导风需手动调节。
- [RN02S13 参考数据](https://github.com/wloop98/MqttIRsendMeidi/blob/24905965ac492b28ae987d902be55fab5dcd07f1/IRsendMeidi.cpp)中的 B、C 字节按低位先发，换算到 MSB 顺序得到 B9 F5，末字节上下风 04/05，防直吹 5B/5C，ECO 24/25。定时关机参考时长表，使用整度自动风扩展段，跨机型推断。
- [COOLIX48 抓码](https://github.com/crankyoldgit/IRremoteESP8266/issues/1787)中定时开机 30/60 分钟样本来自另一款遥控器。按两组 48 位加扩展段发送，未外推其他开机时长。定时取消尚无匹配向量。上述均非 RN10L3(82S) 实测。

## 0.4 定时关机实验修订

参考 [144 位字段布局](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Bosch.h) 与 [公开抓码](https://github.com/crankyoldgit/IRremoteESP8266/issues/1787)。原版固定 B 高三位和 C 模式位，除湿 26℃ 30 分钟发 B2 4D A1 5E D0 FF，扩展 D5 66 00 00 00 3B。候选修订将定时只写入 B 低五位和 C 低两位，前两段均为 B2 4D 01 FE D4 FF，扩展 D5 65 00 00 00 3A。手动风速扩展按 40/60/100 三档试验。独立键没有可靠状态回读，不补发。

这不是万能遥控抓码，也未经 RN10L3 实机验证。若仍有差异，可用外部解调接收头分别记录万能遥控和本应用在相同初始状态下的完整波形，特别核对第三段、最后字节和帧间间隔。
