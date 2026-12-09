/*
 * Copyright 2017-2026 noear.org and authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.noear.solon.codecli.command.admin;

import org.noear.solon.codecli.config.admin.ConfigAdminService;

/**
 * 管理命令的宿主：决定命令是否可用，并提供本工作区的配置管理服务。
 *
 * @author noear 2026/12/9 created
 */
public interface AdminHost {
    /**
     * 是否可用（管理开关已开、所属工作区已就绪）；不可用时命令从补全、/help 与提示中隐藏，直接输入回执「已停用」
     */
    boolean isAvailable();

    /**
     * 本工作区的配置管理服务（每次调用可新建，服务本身无状态）
     */
    ConfigAdminService admin();
}
