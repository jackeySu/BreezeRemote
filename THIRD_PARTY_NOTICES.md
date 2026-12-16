# 第三方组件与参考资料

[MIT](LICENSE) 适用于本项目原创部分。第三方组件保留各自的许可证及版权声明。

| 组件 | 用途 | 许可 |
| --- | --- | --- |
| [ZXing core 3.5.3](https://github.com/zxing/zxing) | 生成二维码 | [Apache-2.0](docs/Apache-2.0.txt) |
| [JmDNS 3.6.5](https://github.com/jmdns/jmdns) | 局域网域名发布 | [Apache-2.0](docs/Apache-2.0.txt) |
| [SLF4J API 和 NOP 2.0.7](https://www.slf4j.org/) | JmDNS 日志接口及空实现 | [MIT](docs/SLF4J-LICENSE.txt) |
| [Gradle Wrapper 8.11.1](https://github.com/gradle/gradle/tree/v8.11.1) | 构建引导脚本和 JAR | [Apache-2.0](docs/Apache-2.0.txt) |

测试另使用 [JUnit 4.13.2](https://github.com/junit-team/junit4)、[Hamcrest Core 1.3](https://github.com/hamcrest/JavaHamcrest) 和 [JSON-java 20240303](https://github.com/stleary/JSON-java)。应用和测试依赖由 Gradle 从 Maven 仓库解析，版本见 [app/build.gradle](app/build.gradle)。

红外编码参考 [IRremoteESP8266 v2.8.6](https://github.com/crankyoldgit/IRremoteESP8266/tree/2bfdf9719250471f004b720e81c14ab00a244836)、[RN02S13 数据](https://github.com/wloop98/MqttIRsendMeidi/blob/24905965ac492b28ae987d902be55fab5dcd07f1/IRsendMeidi.cpp) 和[公开抓码讨论](https://github.com/crankyoldgit/IRremoteESP8266/issues/1787)。参考型号和字段推断见 [IR.md](IR.md)。本项目不包含设备厂商应用、固件或遥控码库。
